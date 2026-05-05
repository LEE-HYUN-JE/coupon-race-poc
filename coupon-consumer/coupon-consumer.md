# coupon-consumer

Kafka에서 발급 이벤트를 가져와 MySQL에 영속화하는 서비스.
`coupon-service`와 완전히 분리된 별도 프로세스로, DB 장애가 발급 응답에 영향을 주지 않는다.

- **Port**: 8082
- **의존 모듈**: `coupon-common`

---

## 역할

```
Kafka (coupon.issued)
        ↓  poll (최대 100건)
coupon-consumer
        ↓  JdbcTemplate.batchUpdate()
MySQL (coupon_issuances)
        ↓  성공 시
ack.acknowledge()  →  offset 커밋
```

`coupon-service`가 Kafka에 빠르게 publish하는 동안, consumer는 자기 페이스로 DB에 기록한다.

---

## 패키지 구조

```
com.example.consumer
├── consumer/
│   ├── CouponKafkaConsumer.java          # @KafkaListener (batch mode)
│   └── CouponIssuanceBatchInserter.java  # JdbcTemplate.batchUpdate()
├── domain/
│   └── CouponIssuance.java              # coupon_issuances 테이블 엔티티
└── config/
    └── KafkaConsumerConfig.java          # batchFactory 빈 (MANUAL ack)
```

---

## Batch INSERT

`JdbcTemplate.batchUpdate()`를 사용해 100건을 단일 네트워크 왕복으로 처리한다.
JPA `saveAll()`은 GeneratedKey 조회를 위해 INSERT 후 SELECT를 추가로 발생시키므로 사용하지 않는다.

```sql
INSERT INTO coupon_issuances (coupon_id, user_id, sequence_number, issued_at)
VALUES (1, 101, 1, ?),
       (1, 102, 2, ?),
       ...
ON DUPLICATE KEY UPDATE coupon_id = coupon_id
```

`ON DUPLICATE KEY UPDATE`는 Kafka at-least-once 재전달 시 같은 이벤트가 두 번 와도 안전하게 무시한다.
`UNIQUE KEY uk_coupon_user (coupon_id, user_id)` 제약이 DB 레벨 최후 방어선이다.

---

## Ack 정책

```
INSERT 성공 → ack.acknowledge()
    → Kafka offset 커밋 → 다음 배치로 진행

INSERT 실패 → ack 호출 안 함
    → Kafka offset 유지 → consumer 재시작 시 같은 메시지 재전달
```

DB 장애 시 메시지는 Kafka에 보존된다. DB 복구 후 consumer를 재시작하면 손실 없이 처리된다.

---

## Kafka Consumer 설정

```yaml
spring.kafka.consumer:
  group-id:          coupon-consumer
  enable-auto-commit: false     # 수동 ack
  max-poll-records:  100        # 배치 크기 상한
  value-deserializer: JsonDeserializer
  properties:
    spring.json.value.default.type: "com.example.common.event.CouponIssuedEvent"
    spring.json.trusted.packages:   "com.example.common.*"
```

`KafkaConsumerConfig`는 `setBatchListener(true)` + `AckMode.MANUAL`로 배치 컨테이너 팩토리를 구성한다.

---

## 파티션 × Consumer 인스턴스

```
topic: coupon.issued (partition × 3)

partition 0 → consumer-1
partition 1 → consumer-2
partition 2 → consumer-3
```

**파티션 수 = consumer 인스턴스 수**로 유지해야 병렬 처리 효율이 최대가 된다.
consumer 인스턴스를 늘리려면 Kafka 파티션 수도 같이 늘려야 한다.

---

## MySQL 스키마

```sql
CREATE TABLE coupon_issuances (
    id              BIGINT   NOT NULL AUTO_INCREMENT,
    coupon_id       BIGINT   NOT NULL,
    user_id         BIGINT   NOT NULL,
    sequence_number INT      NOT NULL,
    issued_at       DATETIME NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_coupon_user (coupon_id, user_id)   -- 멱등성 보장
);
```

---

## 설정 (application.yml)

```yaml
spring:
  datasource:
    url: jdbc:mysql://${DB_HOST:localhost}:3306/coupon_race
    hikari:
      maximum-pool-size: 20
  kafka:
    bootstrap-servers: ${KAFKA_SERVERS:localhost:9092}
server:
  port: ${SERVER_PORT:8082}
```

---

## 실행

```bash
# 로컬
./gradlew :coupon-consumer:bootRun

# Docker
docker compose up -d coupon-consumer
```
