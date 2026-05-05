# coupon-race-poc

대규모 트래픽 환경에서 **선착순 쿠폰 10,000개를 정확히 발급**하는 MSA 시스템 POC.

30,000명이 동시에 클릭해도 초과 발급 없이 10,000건만 처리됨을 부하 테스트로 증명한다.

---

## 요구사항

| 항목 | 내용 |
|---|---|
| 쿠폰 수량 | 10,000개 |
| 예상 동시 요청 | 30,000명 |
| 성공 응답 | `"당신은 N번째 발급자입니다"` |
| 실패 응답 | `"쿠폰이 소진되었습니다"` |
| 멱등성 | 동일 사용자 재요청 시 첫 결과 반환 |
| 정합성 | 초과 발급 절대 불가 |

---

## 핵심 설계 원칙

**왜 DB를 응답 경로에 두지 않는가?**

MySQL 트랜잭션 커밋 시 `fsync` (~1ms) 로 인해 처리량 상한이 ~600 TPS에 묶인다.
30,000 동시 요청을 감당하려면 응답 경로에서 DB를 제거해야 한다.

**해결 방향**

```
Redis EVAL (Lua)  →  사용자 즉시 응답        (응답 속도 = Redis 속도)
Kafka publish     →  비동기 이벤트 발행       (응답 경로 밖)
batch INSERT      →  DB 영속화 (자기 페이스)  (응답 경로 밖)
```

---

## 아키텍처

```
[Admin]
  └─ POST /admin/coupons  →  Redis SET total/count  +  MySQL INSERT
                                      │
                                      ▼
[Client × 30,000]
  └─ POST /api/coupons/issue
         │
         ▼
      [Nginx]  (Least Connection)
       / | \
      /  |  \
[coupon-service × 3]  ──── Redis EVAL(Lua) ────▶  Redis
      │                  ① 멱등 체크 (GET issued)
      │                  ② 잔여 확인 (GET count)
      │                  ③ 카운터 증가 (INCR count)
      │                  ④ 이력 기록  (SET issued)
      │
      ├── 성공 → 즉시 응답 "N번째 발급자"  +  Kafka publish
      └── 소진 → 즉시 응답 "쿠폰이 소진되었습니다"

                    Kafka (coupon.issued, partition × 3)
                           │
                           ▼  poll (최대 100건)
                   [coupon-consumer × 3]
                           │  JdbcTemplate.batchUpdate()
                           ▼
                         MySQL  (coupon_issuances)
```

---

## 모듈 구조

| 모듈 | 역할 | 포트 |
|---|---|---|
| [coupon-common](./coupon-common/coupon-common.md) | 공유 DTO · Redis 키 상수 | — |
| [admin-coupon-service](./admin-coupon-service/admin-coupon-service.md) | 쿠폰 생성 · 초기화 · 상태 조회 | 8081 |
| [coupon-service](./coupon-service/coupon-service.md) | 발급 검증 (Redis Lua) · Kafka 발행 | 8080 |
| [coupon-consumer](./coupon-consumer/coupon-consumer.md) | Kafka 소비 · MySQL batch INSERT | 8082 |

```
coupon-race-poc/
├── coupon-common/              # CouponIssuedEvent, RedisKeys
├── admin-coupon-service/       # 쿠폰 관리 API
├── coupon-service/             # 발급 처리 API + Lua 스크립트
├── coupon-consumer/            # Kafka → MySQL 영속화
├── docker-compose.yml          # 전체 인프라 + 서비스 컨테이너
├── infra/nginx/nginx.conf      # Least Connection 로드밸런서
├── load-test/k6/coupon-issue.js
└── scripts/
    ├── reset.sh                # 테스트 초기화
    └── verify-correctness.sh  # 정합성 검증
```

---

## 멱등성 보장 계층

| 계층 | 수단 | 방어 대상 |
|---|---|---|
| Redis | Lua 내부 `GET issued:{userId}` | 동일 유저 중복 요청 |
| MySQL | `UNIQUE KEY (coupon_id, user_id)` | Kafka at-least-once 재전달 |

---

## 빠른 시작

### 1. 인프라 시작

```bash
docker compose up -d mysql redis kafka
```

### 2. 서비스 빌드 및 실행

```bash
# 전체 빌드
./gradlew build -x test

# 각 서비스 실행 (별도 터미널)
./gradlew :admin-coupon-service:bootRun
./gradlew :coupon-service:bootRun
./gradlew :coupon-consumer:bootRun
```

또는 Docker로 전체 실행:

```bash
./gradlew build -x test
docker compose up -d
```

### 3. 쿠폰 이벤트 생성

```bash
curl -X POST http://localhost:8081/admin/coupons \
  -H 'Content-Type: application/json' \
  -d '{"couponId": 1, "totalCount": 10000}'
```

### 4. 부하 테스트 실행

```bash
k6 run load-test/k6/coupon-issue.js
```

### 5. 정합성 검증

```bash
bash scripts/verify-correctness.sh
```

**기대 결과:**
```
Redis 카운터:  10000 건
MySQL 이력:    10000 건
overIssued:   false
판정: ✅ 정확히 10000건 발급 — 정합성 보장
```

---

## 테스트 반복 실행

```bash
bash scripts/reset.sh   # Redis 키 삭제 + MySQL 초기화
k6 run load-test/k6/coupon-issue.js
bash scripts/verify-correctness.sh
```

---

## 기술 스택

| 분류 | 기술 |
|---|---|
| Language | Java 17 |
| Framework | Spring Boot 3.4, Spring Kafka |
| Cache / Lock | Redis 7.2 (Lua Script) |
| Message Queue | Apache Kafka 3.7 (KRaft mode) |
| Database | MySQL 8.0 |
| Load Balancer | Nginx 1.25 (Least Connection) |
| Load Test | k6 |
| Build | Gradle 9.3 (Multi-module) |
| Container | Docker Compose |
