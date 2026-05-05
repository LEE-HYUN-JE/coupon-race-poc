# admin-coupon-service

쿠폰 이벤트를 생성하고 상태를 모니터링하는 관리 서비스.
이벤트 시작 전 **1회** 호출해 Redis와 MySQL을 초기화한다.

- **Port**: 8081
- **의존 모듈**: `coupon-common`

---

## 역할

| 작업 | 내용 |
|---|---|
| 쿠폰 생성 | Redis `total` / `count` 키 초기화 + MySQL 메타 저장 |
| 쿠폰 초기화 | 테스트 반복 실행 전 Redis 키 삭제 + `coupon_issuances` 초기화 |
| 상태 조회 | Redis 카운터 vs MySQL 이력 수 비교 — 정합성 검증용 |

---

## 패키지 구조

```
com.example.admin
├── controller/
│   ├── AdminController.java
│   └── dto/
│       └── CreateCouponRequest.java   # { couponId, totalCount }
├── service/
│   └── AdminCouponService.java
├── domain/
│   └── Coupon.java                    # coupons 테이블 엔티티
├── repository/
│   └── CouponRepository.java
└── config/
    └── RedisConfig.java
```

---

## API

### `POST /admin/coupons` — 쿠폰 이벤트 생성

```bash
curl -X POST http://localhost:8081/admin/coupons \
  -H 'Content-Type: application/json' \
  -d '{"couponId": 1, "totalCount": 10000}'
```

**내부 동작:**
```
MySQL  → INSERT INTO coupons (id, total_count) VALUES (1, 10000)
Redis  → SET coupon:1:total 10000 EX 86400
Redis  → SET coupon:1:count 0
```

**응답:**
```json
{ "status": "created", "couponId": 1, "totalCount": 10000 }
```

---

### `POST /admin/coupons/{couponId}/reset` — 초기화

부하 테스트를 반복 실행하기 전에 호출한다.

```bash
curl -X POST http://localhost:8081/admin/coupons/1/reset
```

**내부 동작:**
```
MySQL  → DELETE FROM coupon_issuances WHERE coupon_id = 1
Redis  → DEL coupon:1:* (KEYS 패턴)
Redis  → SET coupon:1:total 10000 EX 86400
Redis  → SET coupon:1:count 0
```

**응답:**
```json
{ "status": "reset", "couponId": 1 }
```

---

### `GET /admin/coupons/{couponId}/status` — 상태 조회

부하 테스트 후 정합성을 확인할 때 사용한다.

```bash
curl http://localhost:8081/admin/coupons/1/status
```

**응답:**
```json
{
  "totalCount":       10000,
  "redisCounter":     10000,
  "rdbIssuanceCount": 9997,
  "overIssued":       false
}
```

- `redisCounter` == `totalCount` → 정상 종료
- `rdbIssuanceCount` < `redisCounter` → Kafka consumer 처리 대기 중 (정상)
- `overIssued: true` → Redis Lua 원자성 깨짐 (비정상)

---

## 설정 (application.yml)

```yaml
spring:
  datasource:
    url: jdbc:mysql://${DB_HOST:localhost}:3306/coupon_race
  data:
    redis:
      host: ${REDIS_HOST:localhost}
server:
  port: ${SERVER_PORT:8081}
```

---

## 실행

```bash
# 로컬
./gradlew :admin-coupon-service:bootRun

# Docker
docker compose up -d admin-coupon-service
```
