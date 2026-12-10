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
    public MarketDataSource marketDataSource(CollectProperties props) {
        CollectProperties.Collector cfg = props.collector();

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(cfg.connectTimeout());
        factory.setReadTimeout(cfg.readTimeout());
        RestClient client = RestClient.builder().baseUrl(cfg.baseUrl()).requestFactory(factory).build();

        // 两个数据源共用一个限流器：它们都经过同一个采集服务
        RateLimiter limiter = new RateLimiter(cfg.minInterval());
        MarketDataSource primary = new CollectorHttpDataSource(cfg.primarySource(), client, limiter);
        MarketDataSource fallback = StringUtils.hasText(cfg.fallbackSource())
                ? new CollectorHttpDataSource(cfg.fallbackSource(), client, limiter)
                : null;
        return new FallbackMarketDataSource(primary, fallback);
    }
}
