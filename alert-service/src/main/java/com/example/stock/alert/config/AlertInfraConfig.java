package com.example.stock.alert.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class AlertInfraConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
