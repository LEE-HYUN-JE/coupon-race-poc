package com.example.coupon.controller.dto;

public record CouponIssueResponse(boolean success, String message, int sequenceNumber) {

    public static CouponIssueResponse success(int seq) {
        return new CouponIssueResponse(true, "당신은 " + seq + "번째 발급자입니다", seq);
    }

    public static CouponIssueResponse exhausted() {
        return new CouponIssueResponse(false, "쿠폰이 소진되었습니다", 0);
    }
}
