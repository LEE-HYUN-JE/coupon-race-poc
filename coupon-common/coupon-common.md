# coupon-common

공유 라이브러리 모듈. Spring 의존성 없이 순수 Java 객체만 포함한다.
`coupon-service`와 `coupon-consumer`가 이 모듈에 의존한다.

---

## 역할

서비스 간 계약(Contract)을 정의한다.
- Kafka 메시지 페이로드 형식
- Redis 키 생성 규칙

---

## 패키지 구조

```
com.example.common
├── event/
│   └── CouponIssuedEvent.java   # Kafka 메시지 페이로드
└── redis/
    └── RedisKeys.java           # Redis 키 패턴 상수 및 생성 메서드
```

---

## CouponIssuedEvent

`coupon-service`가 발행하고 `coupon-consumer`가 소비하는 Kafka 메시지 페이로드.

```java
public record CouponIssuedEvent(
        long couponId,
        long userId,
        int  sequenceNumber,
        long issuedAtEpochMilli   // 발급 시각 (Redis 처리 시점)
) {}
```

Java record를 사용하므로 Jackson이 별도 설정 없이 직렬화/역직렬화한다.

---

## RedisKeys

모든 Redis 키는 이 클래스의 static factory method를 통해서만 생성한다.
문자열 리터럴로 키를 직접 조합하면 오타가 서비스 간 불일치를 유발할 수 있다.

```java
RedisKeys.totalKey(1L)           // "coupon:1:total"
RedisKeys.countKey(1L)           // "coupon:1:count"
RedisKeys.issuedKey(1L, 101L)   // "coupon:1:issued:101"
```

| 키 패턴 | 용도 | 생성 주체 |
|---|---|---|
| `coupon:{id}:total` | 최대 발급 수량 (EX 86400) | admin-coupon-service |
| `coupon:{id}:count` | 현재 발급 카운터 (INCR) | coupon-service (Lua) |
| `coupon:{id}:issued:{userId}` | 발급 이력 — 멱등성 키 | coupon-service (Lua) |

---

## 의존성

```gradle
dependencies {
    implementation 'com.fasterxml.jackson.core:jackson-databind:2.17.0'
}
```

Spring Boot BOM을 사용하지 않아 다른 프레임워크에서도 재사용 가능하다.
