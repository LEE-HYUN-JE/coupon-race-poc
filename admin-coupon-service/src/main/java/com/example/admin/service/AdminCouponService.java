package com.example.admin.service;

import com.example.admin.domain.Coupon;
import com.example.admin.repository.CouponRepository;
import com.example.common.redis.RedisKeys;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Map;
import java.util.Set;

@Service
public class AdminCouponService {

    private final CouponRepository couponRepository;
    private final StringRedisTemplate redisTemplate;
    private final JdbcTemplate jdbcTemplate;

    public AdminCouponService(CouponRepository couponRepository,
                              StringRedisTemplate redisTemplate,
                              JdbcTemplate jdbcTemplate) {
        this.couponRepository = couponRepository;
        this.redisTemplate = redisTemplate;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public void createCoupon(long couponId, int totalCount) {
        couponRepository.save(new Coupon(couponId, totalCount));

        redisTemplate.opsForValue().set(
                RedisKeys.totalKey(couponId), String.valueOf(totalCount), Duration.ofDays(1));
        redisTemplate.opsForValue().set(
                RedisKeys.countKey(couponId), "0");
    }

    @Transactional
    public void reset(long couponId) {
        Coupon coupon = couponRepository.findById(couponId)
                .orElseThrow(() -> new IllegalArgumentException("coupon not found: " + couponId));

        jdbcTemplate.update("DELETE FROM coupon_issuances WHERE coupon_id = ?", couponId);

        Set<String> keys = redisTemplate.keys("coupon:" + couponId + ":*");
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }

        redisTemplate.opsForValue().set(
                RedisKeys.totalKey(couponId), String.valueOf(coupon.getTotalCount()), Duration.ofDays(1));
        redisTemplate.opsForValue().set(
                RedisKeys.countKey(couponId), "0");
    }

    public Map<String, Object> status(long couponId) {
        String redisCountStr = redisTemplate.opsForValue().get(RedisKeys.countKey(couponId));
        int redisCount = redisCountStr == null ? 0 : Integer.parseInt(redisCountStr);

        Long rdbCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM coupon_issuances WHERE coupon_id = ?",
                Long.class, couponId);

        return couponRepository.findById(couponId)
                .map(c -> Map.<String, Object>of(
                        "totalCount",      c.getTotalCount(),
                        "redisCounter",    redisCount,
                        "rdbIssuanceCount", rdbCount != null ? rdbCount : 0L,
                        "overIssued",      redisCount > c.getTotalCount()
                ))
                .orElse(Map.of("error", "coupon not found: " + couponId));
    }
}
