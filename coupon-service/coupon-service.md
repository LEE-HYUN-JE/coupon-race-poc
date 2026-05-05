# coupon-service

선착순 쿠폰 발급 요청을 처리하는 핵심 서비스.
Redis Lua 스크립트로 원자적 발급 검증 후 즉시 응답하고, 비동기로 Kafka에 이벤트를 발행한다.

- **Port**: 8080 (Nginx 뒤 N개 Scale-out)
- **의존 모듈**: `coupon-common`

---

## 역할

```
Client → Nginx (Least Connection) → coupon-service
                                         ↓
                                    Redis EVAL (Lua)
                                         ↓
                              ┌──────────┴──────────┐
                           성공 (seq)             실패 (소진)
                              ↓                      ↓
                         Kafka publish           즉시 응답 ❌
                              ↓
                         즉시 응답 ✅
```

DB를 응답 경로에 두지 않는다. 응답 속도 = Redis 처리 속도.

---

## 패키지 구조

```
com.example.coupon
├── controller/
│   ├── CouponController.java
│   └── dto/
│       └── CouponIssueResponse.java   # { success, message, sequenceNumber }
├── service/
│   └── CouponIssueService.java        # EVAL → publish → 응답
└── config/
    ├── RedisConfig.java               # issueCouponScript 빈 등록
    └── KafkaConfig.java               # coupon.issued 토픽 선언
```

---

## API

### `POST /api/coupons/issue` — 쿠폰 발급

```bash
curl -X POST "http://localhost/api/coupons/issue?userId=12345"
```

**성공 응답:**
```json
{ "success": true, "message": "당신은 9999번째 발급자입니다", "sequenceNumber": 9999 }
```

**소진 응답:**
```json
{ "success": false, "message": "쿠폰이 소진되었습니다", "sequenceNumber": 0 }
```

**멱등성 — 동일 userId 재요청:**
```json
{ "success": true, "message": "당신은 9999번째 발급자입니다", "sequenceNumber": 9999 }
```
Redis에 이미 발급 이력이 있으면 같은 번호를 반환한다. Kafka 재발행 없음.

---

## Lua 스크립트 (`issue_coupon.lua`)

Redis 단일 스레드 + Lua 원자성 → GET ~ INCR ~ SET이 단일 연산으로 처리된다.
이 스크립트 실행 중 다른 클라이언트 명령은 끼어들 수 없다.

```lua
-- KEYS[1] = coupon:{couponId}:count
-- KEYS[2] = coupon:{couponId}:issued:{userId}
-- ARGV[1] = totalCount

local existing = redis.call('GET', KEYS[2])
if existing then
    return {1, tonumber(existing)}          -- 재요청 → 기존 번호 반환
end

local current = tonumber(redis.call('GET', KEYS[1]) or '0')
if current >= tonumber(ARGV[1]) then
    return {0, 0}                           -- 소진
end

local seq = redis.call('INCR', KEYS[1])
redis.call('SET', KEYS[2], tostring(seq))

return {1, seq}
```

---

## Kafka 발행

발행은 **fire-and-forget** 방식이다. 사용자는 Redis 처리 완료 시점에 이미 응답을 받았다.

```java
kafkaTemplate.send("coupon.issued", String.valueOf(userId), event)
        .whenComplete((r, ex) -> {
            if (ex != null) log.warn("Kafka publish failed: ...");
        });
```

발행 실패 시 로그만 남긴다. 발급 번호는 이미 Redis에 기록되어 있고, 사용자는 이미 응답을 받은 상태다.

> **주의**: 이 PoC에서는 Kafka 발행 실패 시 DB 미반영이 발생할 수 있다. 운영 환경에서는 Transactional Outbox 패턴 적용이 필요하다.

---

## Kafka 토픽

```
topic:     coupon.issued
partition: 3   (consumer 인스턴스 수와 맞춤)
replica:   1
```

---

## 설정 (application.yml)

```yaml
spring:
  data.redis:
    host: ${REDIS_HOST:localhost}
  kafka:
    bootstrap-servers: ${KAFKA_SERVERS:localhost:9092}
    producer:
      acks: 1
      linger-ms: 5

coupon:
  id:          ${COUPON_ID:1}
  total-count: ${COUPON_TOTAL_COUNT:10000}
```

`totalCount`는 기동 시 `@PostConstruct`에서 Redis `total` 키가 없으면 application.yml 값으로 초기화한다.

---

## Scale-out

coupon-service는 **Stateless**다. Redis가 공유 상태를 관리하므로 인스턴스를 추가해도 정합성이 유지된다.

```
docker compose up --scale coupon-service=3   # 또는 docker-compose.yml의 명시적 3개 컨테이너
```

---

## 실행

```bash
# 로컬
./gradlew :coupon-service:bootRun

# Docker (Nginx + 3개 인스턴스)
docker compose up -d nginx coupon-service-1 coupon-service-2 coupon-service-3
```
