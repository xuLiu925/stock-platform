package com.example.stock.gateway;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * 统一入口。启动类放在 com.example.stock.gateway（不是 com.example.stock）：
 * 网关是 WebFlux，不能扫描到 stock-common 里基于 Servlet 的全局异常处理和 XXL-JOB 配置。
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class GatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(GatewayApplication.class, args);
    }
}
