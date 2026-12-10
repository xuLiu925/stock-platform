package com.example.stock;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * 回测服务：提交回测（RocketMQ 事务消息）、消费执行、报告查询。日线数据通过 Feign 向行情服务获取。
 * <p>
 * 启动类放在 com.example.stock（而不是 backtest 包）：组件扫描也覆盖 stock-common 里的全局异常处理。
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableFeignClients
@MapperScan("com.example.stock.backtest.mapper")
public class BacktestServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(BacktestServiceApplication.class, args);
    }
}
