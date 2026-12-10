package com.example.stock;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 价格提醒服务：模拟盘中行情 → Kafka price-ticks → 按用户设置的条件判断 → Kafka alert-notifications → 通知。
 * <p>
 * 行情是<b>模拟</b>的（以最近一个交易日收盘价为起点的随机游走），只用来演示流式处理，不代表真实价格。
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableFeignClients
@EnableScheduling
@MapperScan("com.example.stock.alert.mapper")
public class AlertServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(AlertServiceApplication.class, args);
    }
}
