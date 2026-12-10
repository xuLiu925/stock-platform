package com.example.stock.backtest.config;

import org.springframework.cloud.openfeign.FeignFormatterRegistrar;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.format.datetime.standard.DateTimeFormatterRegistrar;

/**
 * Feign 把 LocalDate 拼进 URL 时默认按本地化的短格式输出（如 2015/1/16），行情服务按 ISO 解析会返回 400。
 * 统一改成 ISO 格式（2015-01-16）。拆服务后第一次端到端回测时发现的。
 */
@Configuration
public class FeignDateConfig {

    @Bean
    public FeignFormatterRegistrar isoDateFormatterRegistrar() {
        return registry -> {
            DateTimeFormatterRegistrar r = new DateTimeFormatterRegistrar();
            r.setUseIsoFormat(true);
            r.registerFormatters(registry);
        };
    }
}
