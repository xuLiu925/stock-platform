package com.example.stock.datasource;

import com.example.stock.collect.config.CollectProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

@Configuration
public class DataSourceConfig {

    @Bean
    public MarketDataSource marketDataSource(CollectProperties props, RestClient.Builder builder) {
        CollectProperties.Collector cfg = props.collector();

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(cfg.connectTimeout());
        factory.setReadTimeout(cfg.readTimeout());
        // 用 Spring Boot 注入的 Builder 而不是 RestClient.builder()：前者带着观测配置，调用 Python 采集服务会生成客户端 span
        // 并带上 traceparent 头（静态方法创建的 RestClient 不会，链路在这里看不到上游耗时）
        RestClient client = builder.baseUrl(cfg.baseUrl()).requestFactory(factory).build();

        // 两个数据源共用一个限流器：它们都经过同一个采集服务
        RateLimiter limiter = new RateLimiter(cfg.minInterval());
        MarketDataSource primary = new CollectorHttpDataSource(cfg.primarySource(), client, limiter);
        MarketDataSource fallback = StringUtils.hasText(cfg.fallbackSource())
                ? new CollectorHttpDataSource(cfg.fallbackSource(), client, limiter)
                : null;
        return new FallbackMarketDataSource(primary, fallback);
    }
}
