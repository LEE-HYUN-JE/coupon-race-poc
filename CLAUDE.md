# CLAUDE.md — 선착순 쿠폰 발급 POC 코드 컨벤션

## 프로젝트 개요

30,000명 동시 요청, 쿠폰 10,000개 선착순 발급 시스템.
Redis EVAL(Lua) → 즉시 응답 → Kafka publish → batch INSERT 흐름으로 DB를 응답 경로 밖으로 분리.

## 모듈 구조

```
coupon-race-poc/
├── coupon-common/          # 공유 DTO, Redis 키 상수 (Spring 의존성 없음)
├── admin-coupon-service/   # 쿠폰 생성 / 초기화 (port 8081)
├── coupon-service/         # 발급 검증 · Kafka publish (port 8080, Nginx 뒤 N개 Scale-out)
└── coupon-consumer/        # Kafka poll · batch INSERT (port 8082)
```

---

## 코드 컨벤션

### 1. Java 스타일

- **DTO는 record로** 선언한다. `class` + getter 조합 금지.
  ```java
  // Good
  public record CouponIssueResponse(boolean success, String message, int sequenceNumber) {}
  // Bad
  public class CouponIssueResponse { private boolean success; ... }
  ```

- **생성자 주입**만 사용한다. `@Autowired` 필드 주입, setter 주입 금지.
  ```java
  // Good
  public CouponIssueService(StringRedisTemplate redisTemplate, KafkaTemplate<...> kafkaTemplate) { ... }
  // Bad
  @Autowired private StringRedisTemplate redisTemplate;
  ```

- **불변 필드**는 `final`로 선언한다.
  ```java
  private final StringRedisTemplate redisTemplate;   // Good
  private StringRedisTemplate redisTemplate;          // Bad
  ```

- **`var` 사용 금지**. 타입을 명시해 가독성을 유지한다.

- **static factory method** 패턴으로 객체를 생성한다.
  ```java
  CouponIssueResponse.success(seq)
  CouponIssueResponse.exhausted()
  ```

### 2. 주석 정책

- 주석은 WHY가 자명하지 않을 때만 작성한다.
- 코드의 WHAT을 설명하는 주석은 금지한다. 메서드명·변수명으로 대체.
- Javadoc은 공개 API 메서드에만 작성한다. 내부 구현 메서드 금지.

### 3. 패키지 구조 (모듈별)

```
com.example.common
├── event/       # CouponIssuedEvent (Kafka 메시지 페이로드)
└── redis/       # RedisKeys (키 패턴 상수)

com.example.admin
├── controller/  # AdminController
├── service/     # AdminCouponService
├── domain/      # Coupon (JPA Entity)
├── repository/  # CouponRepository (JpaRepository)
└── config/      # RedisConfig

com.example.coupon
├── controller/
│   ├── CouponController
│   └── dto/     # CouponIssueResponse (응답 전용 record)
├── service/     # CouponIssueService
└── config/      # RedisConfig, KafkaConfig

com.example.consumer
├── consumer/    # CouponKafkaConsumer, CouponIssuanceBatchInserter
├── domain/      # CouponIssuance (JPA Entity)
├── repository/  # CouponIssuanceRepository (JpaRepository)
└── config/      # KafkaConsumerConfig
```

### 4. 명명 규칙

| 대상 | 규칙 | 예시 |
|---|---|---|
| 클래스 | PascalCase | `CouponIssueService` |
| 메서드/변수 | camelCase | `batchInsert`, `couponId` |
| 상수 | UPPER_SNAKE_CASE | `TOPIC_COUPON_ISSUED` |
| Kafka 토픽 | kebab-case | `coupon.issued` |
| Redis 키 | kebab 대신 콜론 계층 구조 | `coupon:{id}:count` |
| 환경변수 | UPPER_SNAKE_CASE | `REDIS_HOST`, `KAFKA_SERVERS` |
| application.yml 속성 | kebab-case | `coupon.total-count` |

### 5. 레이어 의존 방향

```
Controller → Service → (Redis / KafkaTemplate / Repository)
```

- Controller는 Service 호출만 한다. Redis / Kafka 직접 접근 금지.
- Service는 다른 Service를 주입받지 않는다 (순환 의존 방지).
- Repository는 JPA / JdbcTemplate만 사용한다. 비즈니스 로직 금지.

### 6. Spring Boot 컨벤션

- `@Component`는 사용하지 않는다. 역할에 맞는 `@Service`, `@Repository`, `@Controller`, `@Configuration`을 사용.
- `@Transactional`은 Service 레이어에서만 선언한다.
- `@Value`는 생성자 파라미터 또는 `@ConfigurationProperties`에서만 사용한다.

### 7. Redis 키 패턴

모든 Redis 키는 `RedisKeys` 클래스의 static factory method를 통해서만 생성한다.
문자열 리터럴로 직접 키를 조합하지 않는다.

```java
// Good
String countKey = RedisKeys.countKey(couponId);
// Bad
String countKey = "coupon:" + couponId + ":count";
```

### 8. Kafka 사용 규칙

- **coupon-service**: `KafkaTemplate.send()`는 fire-and-forget. 발행 실패는 로그만 남긴다.
  응답 경로를 블로킹하지 않는다.
- **coupon-consumer**: `ack.acknowledge()`는 DB INSERT 성공 후에만 호출한다.
  실패 시 ack 금지 → Kafka가 재전달한다.
- batch consumer에서 예외 발생 시 전체 배치를 재처리한다. 부분 ack는 사용하지 않는다.

### 9. 에러 처리

- 사용자에게 노출되는 에러 응답은 `CouponIssueResponse.exhausted()` 형태로 통일한다.
  HTTP 5xx를 쿠폰 소진 응답으로 오해하지 않도록 정상 응답(200)으로 반환한다.
- 내부 장애(Redis 장애 등)는 Spring의 기본 에러 핸들러가 처리하도록 둔다.
  불필요한 try-catch로 에러를 삼키지 않는다.

---

## 실행 방법

### 인프라 시작
```bash
docker compose up -d mysql redis kafka
```

### 쿠폰 생성 (이벤트 시작 전 1회)
```bash
curl -X POST http://localhost:8081/admin/coupons \
  -H 'Content-Type: application/json' \
  -d '{"couponId": 1, "totalCount": 10000}'
```

### 서비스 시작
```bash
./gradlew :coupon-service:bootRun          # 포트 8080
./gradlew :coupon-consumer:bootRun         # 포트 8082
./gradlew :admin-coupon-service:bootRun    # 포트 8081
```

### 부하 테스트 (30,000 VU)
```bash
k6 run load-test/k6/coupon-issue.js
```

### 정합성 검증
```bash
bash scripts/verify-correctness.sh
```

---

## 핵심 불변식

1. Redis `coupon:{id}:count` 값이 `totalCount`를 절대 초과하지 않는다 (Lua 원자성 보장).
2. `coupon_issuances.uk_coupon_user (coupon_id, user_id)` UNIQUE 제약이 DB 레벨 최후 방어선이다.
3. coupon-service는 MySQL을 직접 읽거나 쓰지 않는다.
4. coupon-consumer는 Redis에 직접 접근하지 않는다.