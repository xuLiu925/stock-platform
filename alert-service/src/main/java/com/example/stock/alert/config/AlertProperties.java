package com.example.stock.alert.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * @param simulator 模拟行情
 * @param maxActivePerUser 每个用户最多几条生效中的提醒
 */
@Validated
@ConfigurationProperties(prefix = "stock.alert")
public record AlertProperties(@Valid @NotNull Simulator simulator, @Positive int maxActivePerUser) {

    /**
     * @param enabled    是否推送模拟行情（多个实例时只需要一个推送，其余实例只消费）
     * @param interval   每隔多久给每只股票推一次价格
     * @param volatility    每一跳价格对数收益率的标准差（0.002 ≈ 每跳 0.2%）
     * @param meanReversion 每一跳向收盘价回拉的比例 κ（0 = 纯随机游走；0.001 时长期偏离约 ±4.5%）
     */
    public record Simulator(boolean enabled, @NotNull Duration interval, @Positive double volatility,
                            @PositiveOrZero double meanReversion) {
    }
}
