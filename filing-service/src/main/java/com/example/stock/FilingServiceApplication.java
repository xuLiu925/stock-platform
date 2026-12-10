package com.example.stock;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cloud.openfeign.EnableFeignClients;

/**
 * 公告服务：SEC 公告同步、ES 切块索引、关键词搜索和 RAG 问答。
 * <p>
 * 启动类放在 com.example.stock（而不是 filing 包）：这样组件扫描也覆盖 stock-common 里的全局异常处理和 XXL-JOB 执行器配置。
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableFeignClients
@MapperScan("com.example.stock.filing.mapper")
public class FilingServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(FilingServiceApplication.class, args);
    }
}
