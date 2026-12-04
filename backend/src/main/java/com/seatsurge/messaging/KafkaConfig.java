package com.seatsurge.messaging;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class KafkaConfig {

    /** Three partitions: consumers in one group can scale to three instances, order kept per order id. */
    @Bean
    public NewTopic ordersTopic() {
        return TopicBuilder.name(Topics.ORDERS).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic ordersDeadLetterTopic() {
        return TopicBuilder.name(Topics.ORDERS_DLT).partitions(3).replicas(1).build();
    }

    /**
     * What happens when a consumer throws: retry the record three times a second apart,
     * then park it on the dead-letter topic and move on.
     *
     * <p>Without this, one malformed message would be redelivered forever and block its
     * partition (a "poison pill"). With it, the bad record is preserved for inspection
     * while everything behind it keeps flowing. Spring Boot picks this bean up for every
     * {@code @KafkaListener}.
     */
    @Bean
    public DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafkaTemplate) {
        return new DefaultErrorHandler(new DeadLetterPublishingRecoverer(kafkaTemplate), new FixedBackOff(1000L, 3L));
    }
}
