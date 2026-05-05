package com.example.consumer.consumer;

import com.example.common.event.CouponIssuedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.Acknowledgment;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class CouponKafkaConsumer {

    private static final Logger log = LoggerFactory.getLogger(CouponKafkaConsumer.class);

    private final CouponIssuanceBatchInserter batchInserter;

    public CouponKafkaConsumer(CouponIssuanceBatchInserter batchInserter) {
        this.batchInserter = batchInserter;
    }

    @KafkaListener(
            topics = "${kafka.topic.coupon-issued:coupon.issued}",
            groupId = "${spring.kafka.consumer.group-id:coupon-consumer}",
            containerFactory = "batchFactory"
    )
    public void consume(List<CouponIssuedEvent> events, Acknowledgment ack) {
        if (events.isEmpty()) {
            ack.acknowledge();
            return;
        }
        try {
            batchInserter.batchInsert(events);
            ack.acknowledge();
            log.info("batch INSERT: {}건", events.size());
        } catch (Exception e) {
            // ack 하지 않음 → Kafka offset 유지 → 재전달
            log.error("batch INSERT 실패: {}건, 재처리 예정. error={}", events.size(), e.getMessage());
        }
    }
}
