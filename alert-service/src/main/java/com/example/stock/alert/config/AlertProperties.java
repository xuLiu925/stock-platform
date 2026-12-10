package com.example.stock.alert.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * 提醒服务启动时就定下来的配置。能在运行时改的参数（每人提醒上限、模拟行情的波动率和回拉系数）
 * 在 {@link AlertRuntimeProperties}，绑定同一个前缀 stock.alert，各取各的字段。
 *
 * @param simulator 模拟行情
 */
@Validated
@ConfigurationProperties(prefix = "stock.alert")
public record AlertProperties(@Valid @NotNull Simulator simulator) {

    /**
     * @param enabled  是否推送模拟行情（多个实例时只需要一个推送，其余实例只消费）。决定 TickSimulator Bean 是否创建，改了要重启
     * @param interval 每隔多久给每只股票推一次价格。@Scheduled 在启动时读取，改了要重启
     */
    public record Simulator(boolean enabled, @NotNull Duration interval) {
    }
}
