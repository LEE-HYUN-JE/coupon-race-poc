package com.example.consumer.domain;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "coupon_issuances")
public class CouponIssuance {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "coupon_id", nullable = false)
    private Long couponId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "sequence_number", nullable = false)
    private int sequenceNumber;

    @Column(name = "issued_at", nullable = false)
    private LocalDateTime issuedAt;

    protected CouponIssuance() {}

    public CouponIssuance(Long couponId, Long userId, int sequenceNumber, LocalDateTime issuedAt) {
        this.couponId = couponId;
        this.userId = userId;
        this.sequenceNumber = sequenceNumber;
        this.issuedAt = issuedAt;
    }

    public Long getId() { return id; }
    public Long getCouponId() { return couponId; }
    public Long getUserId() { return userId; }
    public int getSequenceNumber() { return sequenceNumber; }
    public LocalDateTime getIssuedAt() { return issuedAt; }
}
