package com.example.coupon.controller;

import com.example.coupon.controller.dto.CouponIssueResponse;
import com.example.coupon.service.CouponIssueService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/coupons")
public class CouponController {

    private final CouponIssueService couponIssueService;

    public CouponController(CouponIssueService couponIssueService) {
        this.couponIssueService = couponIssueService;
    }

    @PostMapping("/issue")
    public CouponIssueResponse issue(@RequestParam long userId) {
        return couponIssueService.issue(userId);
    }
}
