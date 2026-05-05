package com.example.consumer.consumer;

import com.example.common.event.CouponIssuedEvent;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

@Service
public class CouponIssuanceBatchInserter {

    private static final String SQL =
            "INSERT INTO coupon_issuances (coupon_id, user_id, sequence_number, issued_at) " +
            "VALUES (?, ?, ?, ?) " +
            "ON DUPLICATE KEY UPDATE coupon_id = coupon_id";

    private final JdbcTemplate jdbcTemplate;

    public CouponIssuanceBatchInserter(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public void batchInsert(List<CouponIssuedEvent> events) {
        jdbcTemplate.batchUpdate(SQL, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                CouponIssuedEvent e = events.get(i);
                ps.setLong(1, e.couponId());
                ps.setLong(2, e.userId());
                ps.setInt(3, e.sequenceNumber());
                ps.setTimestamp(4, Timestamp.valueOf(
                        LocalDateTime.ofInstant(
                                Instant.ofEpochMilli(e.issuedAtEpochMilli()),
                                ZoneId.systemDefault()
                        )
                ));
            }

            @Override
            public int getBatchSize() {
                return events.size();
            }
        });
    }
}
