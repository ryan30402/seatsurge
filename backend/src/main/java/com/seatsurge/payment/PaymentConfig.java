package com.seatsurge.payment;

import com.seatsurge.common.AppProperties;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PaymentConfig {

    @Bean
    public WebhookSignature webhookSignature(AppProperties properties) {
        return new WebhookSignature(properties.payment().webhookSecret(), properties.payment().webhookTolerance());
    }
}
