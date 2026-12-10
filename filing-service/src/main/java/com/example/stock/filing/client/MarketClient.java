package com.example.stock.filing.client;

import com.example.stock.common.ApiResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.List;

/**
 * 调行情服务查股票池（stock 表归行情服务，公告服务不直接读这张表）。
 * <p>
 * name 是行情服务在 Nacos 里的服务名，Feign 通过 Spring Cloud LoadBalancer 从 Nacos 取实例地址，不写死 IP 和端口；
 * 现在行情还在单体 stock-app 里，以后拆成 market-service 只改配置 stock.services.market。
 * 超时在 application.yml 的 spring.cloud.openfeign.client.config 里配。
 */
@FeignClient(name = "${stock.services.market:stock-app}", path = "/api/stocks")
public interface MarketClient {

    @GetMapping
    ApiResponse<List<StockBrief>> listActive();

    /** 只取用得到的字段；行情服务返回的其他字段忽略（Spring Boot 默认不因为多出的字段报错） */
    record StockBrief(String symbol, String name) {
    }
}
