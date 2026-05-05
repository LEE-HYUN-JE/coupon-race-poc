package com.example.coupon.service;

import com.example.common.event.CouponIssuedEvent;
import com.example.common.redis.RedisKeys;
import com.example.coupon.config.KafkaConfig;
import com.example.coupon.controller.dto.CouponIssueResponse;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class CouponIssueService {

    private static final Logger log = LoggerFactory.getLogger(CouponIssueService.class);

    private final StringRedisTemplate redisTemplate;
    private final RedisScript<List<Long>> issueCouponScript;
    private final KafkaTemplate<String, CouponIssuedEvent> kafkaTemplate;
    private final long couponId;
    private final int totalCount;

    public CouponIssueService(StringRedisTemplate redisTemplate,
                              RedisScript<List<Long>> issueCouponScript,
                              KafkaTemplate<String, CouponIssuedEvent> kafkaTemplate,
                              @Value("${coupon.id}") long couponId,
                              @Value("${coupon.total-count}") int totalCount) {
        this.redisTemplate = redisTemplate;
        this.issueCouponScript = issueCouponScript;
        this.kafkaTemplate = kafkaTemplate;
        this.couponId = couponId;
        this.totalCount = totalCount;
    }

    @PostConstruct
    void syncTotalCountToRedis() {
        // Redis에 total 키가 없으면 application.yml 값으로 초기화
        // admin-coupon-service가 먼저 초기화했다면 기존 값을 유지한다
        String totalKey = RedisKeys.totalKey(couponId);
        redisTemplate.opsForValue().setIfAbsent(totalKey, String.valueOf(totalCount));
        redisTemplate.opsForValue().setIfAbsent(RedisKeys.countKey(couponId), "0");
        log.info("coupon-service ready: couponId={}, totalCount={}", couponId, totalCount);
    }

    public CouponIssueResponse issue(long userId) {
        List<Long> result = redisTemplate.execute(
                issueCouponScript,
                List.of(RedisKeys.countKey(couponId), RedisKeys.issuedKey(couponId, userId)),
                String.valueOf(totalCount)
        );

        if (result == null || result.get(0) == 0L) {
            return CouponIssueResponse.exhausted();
        }

        int seq = result.get(1).intValue();
        publishAsync(userId, seq);

        return CouponIssueResponse.success(seq);
    }

    private void publishAsync(long userId, int seq) {
        CouponIssuedEvent event = new CouponIssuedEvent(couponId, userId, seq, System.currentTimeMillis());
        kafkaTemplate.send(KafkaConfig.TOPIC_COUPON_ISSUED, String.valueOf(userId), event)
                .whenComplete((r, ex) -> {
                    if (ex != null) {
                        log.warn("Kafka publish failed: couponId={}, userId={}, seq={}", couponId, userId, seq);
                    }
                });
    }
}
