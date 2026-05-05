# 선착순 쿠폰 발급 시스템 — 재설계 계획서

---

## 1. 목표

현재 단일 모놀리식 Spring Boot 앱(Stage 1 ~ 4 비교 코드 혼재)을
**MSA 3-서비스 구조**로 재설계한다.

| 서비스 | 역할 |
|---|---|
| `admin-coupon-service` | 쿠폰 생성 — Redis `SET`, MySQL 메타 저장 |
| `coupon-service` | 발급 검증 — Redis `EVAL(Lua)` → 즉시 응답 → Kafka `publish` |
| `coupon-consumer` | 발급 영속화 — Kafka `poll` → `batch INSERT` → `ack` |

---

## 2. 현재 구조 vs 목표 구조

### 현재 (모놀리스)

```
coupon-race-poc/
└── src/main/java/com/example/coupon/
    ├── service/
    │   ├── v1/ (LockedDb, NaiveDb)       ← 제거
    │   ├── v2/ (Redis, NaiveRedis, SortedSet) ← 제거
    │   └── v3/ (KafkaCouponService, CouponKafkaConsumer, CompensationScheduler)
    └── controller/
        └── CouponController  (v1~v3 엔드포인트 전부 혼재)
```

### 목표 (MSA)

```
coupon-race-poc/
├── admin-coupon-service/   # 독립 Spring Boot 앱 (port: 8081)
├── coupon-service/         # 독립 Spring Boot 앱 (port: 8080) — Nginx 뒤에 N개 Scale-out
├── coupon-consumer/        # 독립 Spring Boot 앱 (port: 8082)
├── docker-compose.yml      # MySQL + Redis + Kafka + Nginx 인프라
└── load-test/k6/           # 최종 부하 테스트만 유지
```

---

## 3. 제거 목록

### 3-1. 소스 파일

| 경로 | 이유 |
|---|---|
| `src/.../service/v1/LockedDbCouponService.java` | 비교 실증용, 목표 아키텍처 외 |
| `src/.../service/v1/NaiveDbCouponService.java` | 비교 실증용, 목표 아키텍처 외 |
| `src/.../service/v2/RedisCouponService.java` | 단순 Redis, Kafka 없음 |
| `src/.../service/v2/NaiveRedisCouponService.java` | 비교 실증용 |
| `src/.../service/v2/SortedSetCouponService.java` | 비교 실증용 |
| `src/.../service/v3/CompensationScheduler.java` | 새 구조에서 Outbox 패턴으로 대체 예정 (아래 조언 참고) |
| `src/.../service/CouponIssueService.java` | 인터페이스 → 단일 구현체로 불필요 |
| `src/main/resources/lua/issue_coupon_sortedset.lua` | SortedSet 비교용 |
| `src/.../controller/CouponController.java` | v1~v2 엔드포인트 포함, 전면 교체 |

### 3-2. 부하 테스트

| 파일 | 이유 |
|---|---|
| `load-test/k6/stage1-locked.js` | v1 전용 |
| `load-test/k6/stage1-naive.js` | v1 전용 |
| `load-test/k6/stage2-redis-naive.js` | v2 전용 |
| `load-test/k6/stage2-redis.js` | v2 전용 |
| `load-test/k6/stage2-sorted-set.js` | v2 전용 |
| `load-test/k6/stage4-cluster.js` | cluster 전용, 최종 구조로 대체 |

### 3-3. 인프라

| 파일 | 이유 |
|---|---|
| `docker-compose.cluster.yml` | 기존 cluster 구성, 새 MSA compose로 대체 |

---

## 4. 유지 및 수정 목록

| 항목 | 변경 내용 |
|---|---|
| `lua/issue_coupon.lua` | Redis 키를 `coupon:{couponId}:count`, `coupon:{couponId}:issued:{userId}` 로 변경 — 다중 쿠폰 지원 |
| `domain/CouponIssuance.java` | `coupon-consumer` 모듈로 이동, `UNIQUE KEY uk_coupon_user (coupon_id, user_id)` 반영 |
| `dto/CouponIssuedEvent.java` | 공유 라이브러리로 분리 (coupon-service / coupon-consumer 공용) |
| `dto/CouponIssueResponse.java` | `coupon-service` 모듈로 이동 |
| `config/KafkaConfig.java` | `TOPIC_COMPENSATION` 제거, `coupon.issued` (partition=3, replica=1) 만 유지 |
| `config/RedisConfig.java` | `issueCouponSortedSetScript` 빈 제거 |
| `config/RedisKeys.java` | 키 패턴을 `coupon:{couponId}:*` 형태로 변경 |
| `docker-compose.yml` | Nginx + spring 컨테이너 추가 (MSA 3-서비스 반영) |
| `docker/mysql/init.sql` | `coupons.issued_count` 컬럼 제거 — Redis가 카운터 담당 |
| `infra/nginx/nginx.conf` | upstream 서버명을 `coupon-service` 컨테이너명에 맞게 수정 |
| `load-test/k6/stage3-kafka.js` | 최종 테스트 파일로 재활용, URL 및 VU 수 조정 |
| `scripts/verify-correctness.sh` | 최종 정합성 검증 스크립트로 유지 |

---

## 5. 신규 모듈 구조 (Gradle Multi-module)

```
coupon-race-poc/
├── settings.gradle              # include 'admin-coupon-service', 'coupon-service', 'coupon-consumer'
├── build.gradle                 # 공통 의존성 (Spring Boot BOM)
├── admin-coupon-service/
│   └── src/main/java/…
│       ├── AdminCouponApplication.java
│       ├── controller/AdminController.java   # POST /admin/coupons, POST /admin/reset
│       └── service/AdminCouponService.java   # SET coupon:{id}:total, SET coupon:{id}:count
├── coupon-service/
│   └── src/main/java/…
│       ├── CouponServiceApplication.java
│       ├── controller/CouponController.java  # POST /api/coupons/issue
│       ├── service/CouponIssueService.java   # EVAL Lua → respond → publish
│       └── config/{RedisConfig, KafkaConfig, RedisKeys}
├── coupon-consumer/
│   └── src/main/java/…
│       ├── CouponConsumerApplication.java
│       ├── consumer/CouponKafkaConsumer.java  # poll → batch INSERT → ack
│       └── domain/CouponIssuance.java
├── docker-compose.yml
├── infra/nginx/nginx.conf
└── load-test/k6/coupon-issue.js   # 30,000 VU 부하 테스트
```

---

## 6. 서비스별 핵심 구현 포인트

### admin-coupon-service
```
POST /admin/coupons
  body: { couponId, totalCount }
  → SET coupon:{couponId}:total {totalCount} EX 86400
  → SET coupon:{couponId}:count 0
  → INSERT INTO coupons (id, total_count) VALUES (?, ?) ON DUPLICATE KEY UPDATE total_count=?

POST /admin/reset
  → DEL coupon:* (SCAN 방식)
  → TRUNCATE coupon_issuances
```

### coupon-service
```
POST /api/coupons/issue?couponId={id}&userId={uid}
  1. totalCount = localCache.get(couponId)   # 시작 시 1회 로딩
  2. EVAL lua → {status, seq}
  3. status=0 → 200 {"success":false, "message":"쿠폰이 소진되었습니다"}
  4. status=1 → kafkaTemplate.send(...)      # 비동기 fire-and-forget
             → 200 {"success":true, "message":"당신은 {seq}번째 발급자입니다"}
```

### coupon-consumer
```
@KafkaListener(batch=true, containerFactory="batchFactory")
void consume(List<CouponIssuedEvent> events, Acknowledgment ack) {
    issuanceRepository.batchInsert(events);  // 단일 네트워크 왕복
    ack.acknowledge();
}

// batch INSERT SQL
INSERT INTO coupon_issuances (coupon_id, user_id, sequence_number, issued_at)
VALUES (?,?,?,?), (?,?,?,?), ...
ON DUPLICATE KEY UPDATE coupon_id = coupon_id  -- 멱등성
```

### MySQL 스키마 변경
```sql
-- issued_count 제거 (Redis가 담당)
CREATE TABLE coupons (
    id          BIGINT NOT NULL,
    total_count INT    NOT NULL,
    PRIMARY KEY (id)
);

-- UNIQUE 키를 (coupon_id, user_id) 복합 키로 변경 (다중 쿠폰 지원)
CREATE TABLE coupon_issuances (
    id              BIGINT   NOT NULL AUTO_INCREMENT,
    coupon_id       BIGINT   NOT NULL,
    user_id         BIGINT   NOT NULL,
    sequence_number INT      NOT NULL,
    issued_at       DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_coupon_user (coupon_id, user_id)
);
```

---

## 7. Kafka Consumer 배치 설정

```yaml
# coupon-consumer/application.yml
spring:
  kafka:
    consumer:
      max-poll-records: 100    # 한 번에 최대 100건 pull
      enable-auto-commit: false

kafka:
  listener:
    ack-mode: MANUAL
    type: BATCH                # batch=true 모드
```

---

## 8. 단계별 작업 순서

| 순서 | 작업 |
|---|---|
| 1 | 불필요 소스 파일 제거 (v1, v2 서비스, SortedSet Lua) |
| 2 | Gradle Multi-module 구조로 전환 (settings.gradle 수정) |
| 3 | `admin-coupon-service` 모듈 신규 생성 |
| 4 | `coupon-service` 모듈 — 기존 v3 KafkaCouponService 이식 + 키 패턴 변경 |
| 5 | `coupon-consumer` 모듈 — 기존 CouponKafkaConsumer 이식 + batch INSERT 전환 |
| 6 | Lua 스크립트 키 패턴 변경 (`coupon:{couponId}:*`) |
| 7 | MySQL 스키마 변경 (issued_count 제거, UNIQUE 키 변경) |
| 8 | `docker-compose.yml` MSA 구성으로 재작성 |
| 9 | k6 부하 테스트 파일 정리 (최종 1개) |
| 10 | 30,000 VU 부하 테스트 실행 → 10,000건 정확히 처리됨을 증명 |

---

## 9. 검증 기준 (완료 조건)

```bash
# 부하 테스트 후 정합성 확인
curl http://localhost:8081/admin/status

# 기대 결과
{
  "redisCounter": 10000,       # Redis INCR 값
  "rdbIssuanceCount": 10000,   # MySQL 실제 row 수
  "overIssued": false          # 초과 발급 없음
}

# k6 threshold
coupon_success count <= 10000   # 성공 건수가 10,000을 초과하면 실패
```

---

---

## 부록: 추가 설계 조언

### A. Nginx에서 쿠폰 마감 사전 차단 (Rate Limiting)

현재 nginx.conf는 단순 로드밸런서 역할만 한다.
`limit_req` 모듈을 활용하면 coupon-service 에 닿기 전에 과잉 트래픽을 Nginx 레벨에서 차단할 수 있다.

```nginx
# 동일 IP당 초당 10건으로 제한 — 봇/스크립트 공격 차단
limit_req_zone $binary_remote_addr zone=coupon_limit:10m rate=10r/s;

location /api/coupons/issue {
    limit_req zone=coupon_limit burst=20 nodelay;
    limit_req_status 429;
    proxy_pass http://coupon-cluster;
}
```

**효과**: Redis까지 가지 않고 Nginx 메모리 연산(~수십 μs)으로 즉시 429 반환.
10,000개 소진 후 트래픽도 같은 방식으로 막을 수 있다.

---

### B. Redis 멱등성 키 TTL 설정 (메모리 관리)

`coupon:{couponId}:issued:{userId}` 키가 쿠폰 발급 후 영구 유지되면
유저 수 × 쿠폰 수만큼 키가 누적된다.

```lua
-- SET 호출 시 EX 옵션 추가 (예: 30일)
redis.call('SET', KEYS[2], tostring(seq), 'EX', 2592000)
```

**트레이드오프**: TTL이 만료되면 같은 유저가 동일 쿠폰을 재요청해도 멱등 체크를 통과한다.
이벤트 유효 기간에 맞춰 충분히 길게 설정하면 실질적 문제는 없다.

---

### C. coupon-service `totalCount` 로컬 캐시 vs Redis READ

현재 설계에서 `totalCount`는 서버 시작 시 1회 로딩하여 메모리에 캐시한다.
여기서 주의해야 할 점:

- 인스턴스가 3개 이상 뜨면 각자 별도로 Redis에서 읽는다 (문제 없음)
- **캐시 갱신 시점**: 쿠폰 총수량 변경 시 각 인스턴스 재시작이 필요하다
- **개선 방향**: Redis Pub/Sub으로 `totalCount` 변경 이벤트를 broadcast → 무중단 캐시 갱신

---

### D. coupon-consumer — JDBC batch INSERT vs JPA saveAll

현재 `CouponKafkaConsumer`는 `issuanceRepository.save(issuance)` 를 단건 호출한다.
목표 아키텍처는 `batch INSERT` 이므로 두 가지 선택지가 있다:

| 방식 | 장점 | 단점 |
|---|---|---|
| `JPA saveAll()` + `spring.jpa.properties.hibernate.jdbc.batch_size=100` | 코드 변경 최소 | Hibernate가 id를 가져오기 위해 INSERT 후 SELECT를 날릴 수 있음 |
| `JdbcTemplate.batchUpdate()` | 완전한 단일 왕복 보장 | SQL 직접 작성 필요 |

성능 증거 확보가 목적이므로 `JdbcTemplate.batchUpdate()`를 권장한다.

---

### E. Kafka `acks` 설정 — 안정성 vs 처리량

현재 `acks=1` (leader 확인만). Kafka 리더 장애 시 메시지 유실 가능성 있다.

```yaml
# coupon-service/application.yml
spring.kafka.producer:
  acks: all            # leader + ISR 전체 확인
  retries: 3
  retry-backoff-ms: 100
```

PoC 환경에서는 `acks=1`로 충분하지만, "초과 발급 절대 불가" 요구사항을 만족하려면
`acks=all` + `min.insync.replicas=2` 조합을 고려해야 한다.

---

### F. 쿠폰 오픈 시각 게이팅 (14:00:00 정각 제어)

아키텍처 문서에 "오픈 시각 14:00:00 정각" 이 명시되어 있지만
현재 설계에 시간 게이트가 없다.

```java
// coupon-service 내부 — 간단한 시간 게이트
if (LocalTime.now().isBefore(eventOpenTime)) {
    return ResponseEntity.status(425).body("이벤트가 아직 시작되지 않았습니다");
}
```

또는 Nginx에서 처리:
```nginx
# 14시 이전 요청을 503으로 차단
if ($time_iso8601 < "2026-05-04T14:00:00") {
    return 503 "Event not started";
}
```

Nginx 방식이 더 빠르게 차단하지만 시각 동기화(NTP) 의존성이 생긴다.
서비스 레이어에서 처리하면 쿠폰별 오픈 시각을 유연하게 제어할 수 있다.