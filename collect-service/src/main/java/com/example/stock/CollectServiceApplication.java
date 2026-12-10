package com.example.stock;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * 采集服务：调度采集（XXL-JOB / 手动接口）、数据源主备和限流，取到的数据通过 RocketMQ 发给行情服务写库。
 * <p>
 * 启动类放在 com.example.stock：组件扫描也覆盖 stock-common 里的全局异常处理和 XXL-JOB 执行器配置。
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableFeignClients
@MapperScan("com.example.stock.collect.mapper")
public class CollectServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(CollectServiceApplication.class, args);
    }
}
