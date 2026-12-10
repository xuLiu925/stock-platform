package com.example.stock.backtest.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.time.Duration;

/**
 * 回测服务的运行时参数（前缀 stock.backtest）：放在 Nacos（backtest-service.yaml），改了不用重启。
 * 由 {@link com.example.stock.common.config.RefreshableProperties} 绑定和刷新，见 {@link BacktestInfraConfig}。
 * <p>
 * 故障演练开关放这里最有用：以前要改配置、重启服务才能打开“本地事务前后停顿”，
 * 现在在 Nacos 里改成 DELAY_AFTER_INSERT，下一次提交回测就会停顿，演练完再改回 NONE。
 *
 * @param maxSymbols        一个回测任务最多几只股票
 * @param localTxFault      故障演练：本地事务（插入任务）前后故意停顿，用来在半消息已发出时杀进程
 * @param localTxFaultDelay 上面停顿的时长
 */
public record BacktestRuntimeProperties(@Positive @Max(100) int maxSymbols,
                                        @NotNull LocalTxFault localTxFault,
                                        @NotNull Duration localTxFaultDelay) {

    public enum LocalTxFault { NONE, DELAY_BEFORE_INSERT, DELAY_AFTER_INSERT }
}
