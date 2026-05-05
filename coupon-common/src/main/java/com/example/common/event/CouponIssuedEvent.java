package com.example.common.event;

public record CouponIssuedEvent(
        long couponId,
        long userId,
        int sequenceNumber,
        long issuedAtEpochMilli
) {}
