package com.example.admin.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "coupons")
public class Coupon {

    @Id
    private Long id;

    @Column(name = "total_count", nullable = false)
    private int totalCount;

    protected Coupon() {}

    public Coupon(Long id, int totalCount) {
        this.id = id;
        this.totalCount = totalCount;
    }

    public Long getId() { return id; }
    public int getTotalCount() { return totalCount; }
}
