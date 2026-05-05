package com.example.common.redis;

public final class RedisKeys {

    private static final String TOTAL_PATTERN  = "coupon:%d:total";
    private static final String COUNT_PATTERN  = "coupon:%d:count";
    private static final String ISSUED_PATTERN = "coupon:%d:issued:%d";

    public static String totalKey(long couponId) {
        return String.format(TOTAL_PATTERN, couponId);
    }

    public static String countKey(long couponId) {
        return String.format(COUNT_PATTERN, couponId);
    }

    public static String issuedKey(long couponId, long userId) {
        return String.format(ISSUED_PATTERN, couponId, userId);
    }

    private RedisKeys() {}
}
