package com.example.stock.collect.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;
import java.time.LocalDate;

/**
 * 采集服务的配置（application.yml 中 stock.collector / stock.collect），启动时校验。
 * 拆服务前在单体的 StockProperties 里。
 */
@Validated
@ConfigurationProperties(prefix = "stock")
public record CollectProperties(@Valid @NotNull Collector collector,
                                @Valid @NotNull Collect collect) {

    public record Collector(@NotBlank String baseUrl,
                            @NotBlank String primarySource,
                            String fallbackSource,
                            @NotNull Duration connectTimeout,
                            @NotNull Duration readTimeout,
                            @NotNull Duration minInterval,
                            int maxAttempts,
                            @NotNull Duration backoffBase,
                            @NotNull Duration rateLimitedBackoff) {
    }

    /**
     * @param defaultStart 回补默认起点；库里没有数据的股票做每日更新时也从这天开始
     * @param sendTimeout  发消息给行情服务的超时
     */
    public record Collect(@NotNull LocalDate defaultStart,
                          @NotNull Duration sendTimeout,
                          @Valid @NotNull Executor executor) {
    }

    public record Executor(int coreSize, int maxSize, int queueCapacity) {
    }
}
