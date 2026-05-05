package com.example.coupon.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaConfig {

    public static final String TOPIC_COUPON_ISSUED = "coupon.issued";

    @Bean
    public NewTopic couponIssuedTopic() {
        return TopicBuilder.name(TOPIC_COUPON_ISSUED)
                .partitions(3)
                .replicas(1)
                .build();
    }
}
