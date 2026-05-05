package com.example.admin.controller;

import com.example.admin.controller.dto.CreateCouponRequest;
import com.example.admin.service.AdminCouponService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/admin")
public class AdminController {

    private final AdminCouponService adminCouponService;

    public AdminController(AdminCouponService adminCouponService) {
        this.adminCouponService = adminCouponService;
    }

    @PostMapping("/coupons")
    public ResponseEntity<Map<String, Object>> createCoupon(@RequestBody CreateCouponRequest request) {
        adminCouponService.createCoupon(request.couponId(), request.totalCount());
        return ResponseEntity.ok(Map.of(
                "status", "created",
                "couponId", request.couponId(),
                "totalCount", request.totalCount()
        ));
    }

    @PostMapping("/coupons/{couponId}/reset")
    public ResponseEntity<Map<String, Object>> reset(@PathVariable long couponId) {
        adminCouponService.reset(couponId);
        return ResponseEntity.ok(Map.of("status", "reset", "couponId", couponId));
    }

    @GetMapping("/coupons/{couponId}/status")
    public ResponseEntity<Map<String, Object>> status(@PathVariable long couponId) {
        return ResponseEntity.ok(adminCouponService.status(couponId));
    }
}
