package com.example.stock.alert.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * 提醒服务的运行时参数（前缀 stock.alert）：放在 Nacos（alert-service.yaml），改了不用重启，下一跳 / 下一个请求生效。
 * 由 {@link com.example.stock.common.config.RefreshableProperties} 绑定和刷新，见 {@link AlertInfraConfig}。
 * 只在启动时用的配置（模拟行情的开关和间隔）在 {@link AlertProperties}。
 *
 * @param maxActivePerUser 每个用户最多几条生效中的提醒
 * @param simulator        模拟行情的参数
 */
public record AlertRuntimeProperties(@Positive int maxActivePerUser, @Valid @NotNull Simulator simulator) {

    /**
     * @param volatility    每一跳价格对数收益率的标准差（0.002 ≈ 每跳 0.2%）
     * @param meanReversion 每一跳向收盘价回拉的比例 κ（0 = 纯随机游走；0.001 时长期偏离约 ±4.5%）
     */
    public record Simulator(@Positive @DecimalMax("0.1") double volatility,
                            @PositiveOrZero @DecimalMax("1") double meanReversion) {
    }
}
