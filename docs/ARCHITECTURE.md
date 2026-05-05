# 선착순 쿠폰 발급 시스템 아키텍처 설계서

---

## 요구사항

| 항목 | 내용 |
|---|---|
| 오픈 시각 | 14:00:00 정각 |
| 쿠폰 수량 | 10,000개 |
| 예상 동시 클릭 | 30,000명 |
| 성공 응답 | `"당신은 N번째 발급자입니다"` |
| 실패 응답 | `"쿠폰이 소진되었습니다"` |
| 멱등성 | 동일 사용자 재요청 시 첫 결과 반환 |
| 정합성 | 초과 발급 절대 불가 |

---

## 핵심 설계 원칙

**처리량 문제**: DB 트랜잭션 커밋 시 `fsync`(~1ms)가 처리량 상한을 ~600 TPS로 제한한다.  
DB를 사용자 응답 경로에 두면 요구사항을 만족할 수 없다.

**해결 방향**:
- `EVAL` (Lua Script) 로 발급 검증/카운팅 → 사용자 즉시 응답
- Kafka `publish → poll → batch INSERT` 로 DB 영속화는 별도 서비스가 처리

---

## 전체 아키텍처

```mermaid
flowchart LR
    ADMIN["🔧 Admin\n쿠폰 등록"]
    C["👤 Client\n30,000 req"]

    subgraph LB["Load Balancer"]
        NGINX["Nginx\nLeast Connection"]
    end

    subgraph CS["coupon-service × N"]
        API["EVAL (Lua)\n→ publish\n→ 즉시 응답"]
    end

    subgraph INFRA["Infrastructure"]
        REDIS["Redis\nSET · GET · INCR · EVAL"]
        KAFKA["Kafka\ntopic: coupon.issued\npartition × 3"]
    end

    subgraph CC["coupon-consumer × M"]
        CONSUMER["poll\n→ batch INSERT\n→ ack"]
    end

    DB["MySQL\ncoupon_issuances"]

    OK["✅ N번째 발급자"]
    FAIL["❌ 쿠폰 소진"]

    ADMIN -->|"SET total_count"| REDIS
    C --> LB --> CS
    CS -->|"EVAL"| REDIS
    REDIS --> OK
    REDIS --> FAIL
    CS -->|"publish"| KAFKA
    KAFKA -->|"poll (batch)"| CC
    CC -->|"executeBatch"| DB
```

---

## 서비스 구성

### coupon-service — 발급 검증 서버

**책임**: 요청 수신 → `EVAL` → 즉시 응답 → `publish`

- DB를 직접 건드리지 않는다. 응답 경로의 전부는 Redis다.
- Stateless → 인스턴스 추가로 처리량 수평 확장.
- Redis가 공유 자원이므로 Redis가 다음 병목이 된다.

### coupon-consumer — 발급 이력 저장 서버

**책임**: `poll` → `batch INSERT` → `ack`

- coupon-service와 완전히 분리된 별도 프로세스.
- coupon-service가 Kafka에 빠르게 `publish`하는 동안, consumer는 자기 페이스로 DB에 기록한다.
- **파티션 수 = consumer 인스턴스 수** 로 병렬 처리 단위를 조정한다.

---

## 컴포넌트 상세

### Redis — `SET` · `GET` · `INCR` · `EVAL`

단일 스레드이므로 모든 명령이 직렬 처리된다.

**Admin 쿠폰 등록 시:**
```
SET coupon:{couponId}:total 10000 EX 86400
                                     └── TTL: 이벤트 종료 후 자동 만료
SET coupon:{couponId}:count 0
```
`total_count`는 서버 시작 시 1회 조회 후 메모리에 캐시한다. 요청마다 DB를 조회하지 않는다.

**유저 발급 요청 시 — `EVAL` (Lua Script):**

`EVAL`은 스크립트 전체를 단일 원자적 연산으로 실행한다.  
실행 중 다른 클라이언트 명령이 절대 끼어들 수 없다.

```lua
-- KEYS[1] = coupon:{couponId}:count
-- KEYS[2] = coupon:{couponId}:issued:{userId}
-- ARGV[1] = totalCount (캐시된 값)

-- ① GET: 멱등 체크
local existing = redis.call('GET', KEYS[2])
if existing then return {1, tonumber(existing)} end   -- 재요청 → 기존 번호 반환

-- ② GET: 잔여 확인
local count = tonumber(redis.call('GET', KEYS[1]) or '0')
if count >= tonumber(ARGV[1]) then return {0, 0} end  -- 마감

-- ③ INCR: 원자적 증가 → 발급 번호 확보
local seq = redis.call('INCR', KEYS[1])

-- ④ SET: 발급 이력 기록 (멱등성 키)
redis.call('SET', KEYS[2], tostring(seq))

return {1, seq}
```

**Redis 키 구조:**

| 키 | 명령 | 역할 |
|---|---|---|
| `coupon:{id}:total` | `SET` / `GET` | 최대 발급 수량 (Admin 등록) |
| `coupon:{id}:count` | `INCR` / `GET` | 현재 발급 카운터 |
| `coupon:{id}:issued:{userId}` | `SET` / `GET` | 발급 이력 (멱등성) |

쿠폰 종류가 7,000개여도 키 패턴만 늘어나고 Lua 로직은 동일하다.

---

### Kafka — `publish` · `poll` · `offset` · `ack`

coupon-service와 coupon-consumer 사이의 메시지 버스.

```
topic: coupon.issued  (partition × 3, replica × 1)

partition 0: [msg1, msg4, msg7, ...]  ← consumer-1 담당
partition 1: [msg2, msg5, msg8, ...]  ← consumer-2 담당
partition 2: [msg3, msg6, msg9, ...]  ← consumer-3 담당
              └── offset: 어디까지 읽었는지 기록
```

**publish**: coupon-service가 Redis 성공 후 즉시 호출. 사용자는 이미 응답받은 상태.

**poll**: consumer가 Kafka에서 메시지를 가져오는 행위. 배치로 N건을 한 번에 가져온다.

**배치 처리 트리거**: 두 조건 중 먼저 충족되는 쪽:
- `max.poll.records` 도달 (건수 충족, 예: 100건)
- `fetch.max.wait.ms` 경과 (시간 초과, 예: 500ms)

99건에서 발급이 끝나도 500ms 후 타임아웃이 발생해 99건을 처리한다. 영원히 대기하지 않는다.

**ack**: DB INSERT 성공 후에만 호출한다.

```
INSERT 성공 → ack.acknowledge()
    → Kafka: offset 커밋 (처리 완료 기록)
    → 다음 메시지로 진행

INSERT 실패 → ack 호출 안 함
    → Kafka: offset 그대로 유지
    → consumer 재시작 시 같은 메시지 재전달
```

DB 장애 시 메시지는 Kafka에 보존된다. 복구 후 consumer가 이어서 처리한다.

---

### MySQL — `batch INSERT` · `UNIQUE`

응답 경로 밖에 있다. consumer가 자기 페이스로 기록한다.

**batch INSERT**: 같은 테이블에 INSERT하는 구조면 값이 달라도 한 번의 네트워크 왕복으로 N건 처리.

```sql
-- 쿠폰 종류·유저 모두 달라도 구조(테이블)가 같으면 배치 가능
INSERT INTO coupon_issuances (coupon_id, user_id, sequence_number, issued_at)
VALUES (1, 101, 1, ?),      -- 쿠폰 1번, 유저 101
       (1, 102, 2, ?),      -- 쿠폰 1번, 유저 102
       (237, 205, 1, ?),    -- 쿠폰 237번, 유저 205  ← 종류 달라도 됨
       (891, 306, 1, ?);    -- 쿠폰 891번, 유저 306
```

**UNIQUE 제약**: Kafka at-least-once 재전달로 같은 메시지가 두 번 오면 `user_id UNIQUE` 위반으로 차단된다. 중복 없이 처리 완료 후 `ack`.

```sql
UNIQUE KEY uk_coupon_user (coupon_id, user_id)  -- 같은 쿠폰을 같은 유저에게 중복 발급 방지
```

---

## 전체 흐름 — 키워드 중심

### 발급 성공

```
① Admin: SET coupon:1:total 10000
                SET coupon:1:count 0

② Client → Nginx (Least Connection) → coupon-service

③ coupon-service: EVAL
   GET  coupon:1:issued:{userId} → 없음 (신규)
   GET  coupon:1:count           → 9,999 < 10,000
   INCR coupon:1:count           → 10,000  ← 이 값이 N
   SET  coupon:1:issued:{userId} → "10000"
   return {1, 10000}

④ coupon-service → Client: "10,000번째 발급자입니다" ✅

⑤ coupon-service: publish → topic: coupon.issued
   { couponId:1, userId, seq:10000, issuedAt }

⑥ coupon-consumer: poll (batch)
   executeBatch (100건 1회 왕복)
   ack → offset 커밋
```

### 마감

```
③ EVAL
   GET coupon:1:count → 10,000 >= 10,000
   return {0, 0}

④ Client: "쿠폰이 소진되었습니다" ❌
   (publish 없음, MySQL 접근 없음)
```

### 동일 사용자 재요청

```
③ EVAL
   GET coupon:1:issued:{userId} → "9999" (이미 존재)
   return {1, 9999}  ← 같은 번호 반환

④ Client: "9,999번째 발급자입니다" ✅
   (publish 없음 — 중복 이벤트 차단)
```

---

## 멱등성 보장 계층

| 계층 | 키워드 | 대상 |
|---|---|---|
| Redis | `GET coupon:issued:{userId}` (Lua 내부) | 동일 유저 중복 요청 |
| MySQL | `UNIQUE KEY uk_coupon_user` | Kafka at-least-once 중복 메시지 |

---

## 확장 포인트

| 병목 | 해결 방향 |
|---|---|
| coupon-service 처리량 | 인스턴스 추가 (Stateless) |
| Redis 처리량 | Redis Cluster (키 샤딩) |
| coupon-consumer 처리량 | 파티션 수 증가 = consumer 인스턴스 수 증가 |
| MySQL 쓰기 부하 | `batch_size` 튜닝, read replica 분리 |