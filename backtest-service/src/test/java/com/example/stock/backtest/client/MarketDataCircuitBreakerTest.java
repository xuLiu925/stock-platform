package com.example.stock.backtest.client;

import com.alibaba.csp.sentinel.slots.block.RuleConstant;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRule;
import com.alibaba.csp.sentinel.slots.block.degrade.DegradeRuleManager;
import com.example.stock.backtest.service.BacktestRunner;
import feign.FeignException;
import feign.Request;
import feign.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 和 Nacos 里 backtest-degrade-rules 的异常比例规则相同：10 秒内至少 5 个请求、异常比例 ≥ 50% 就熔断 30 秒 */
class MarketDataCircuitBreakerTest {

    private final LocalDate d = LocalDate.of(2024, 1, 2);

    @AfterEach
    void clear() {
        DegradeRuleManager.loadRules(List.of());
    }

    private static FeignException error(int status) {
        Request req = Request.create(Request.HttpMethod.GET, "http://stock-app/x", Map.of(), null,
                StandardCharsets.UTF_8, null);
        return FeignException.errorStatus("MarketClient#series", Response.builder()
                .status(status).reason("x").request(req).headers(Map.of()).body("{}", StandardCharsets.UTF_8).build());
    }

    private static void loadRule() {
        DegradeRule rule = new DegradeRule(MarketData.SERIES_RESOURCE)
                .setGrade(RuleConstant.DEGRADE_GRADE_EXCEPTION_RATIO)
                .setCount(0.5).setMinRequestAmount(5).setStatIntervalMs(10_000).setTimeWindow(30);
        DegradeRuleManager.loadRules(List.of(rule));
    }

    @Test
    void opensAfterRepeatedServerErrorsAndStopsCalling() {
        loadRule();
        MarketClient client = mock(MarketClient.class);
        when(client.series(any(), any(), any())).thenThrow(error(503));
        MarketData data = new MarketData(client);

        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> data.series("AAPL", d, d)).isInstanceOf(FeignException.class);
        }
        // 熔断打开：直接失败，不再调用行情服务；仍然是“临时失败”，交给 RocketMQ 重试
        assertThatThrownBy(() -> data.series("AAPL", d, d))
                .isInstanceOf(MarketData.MarketUnavailableException.class)
                .satisfies(e -> assertThat(BacktestRunner.isPermanent(e)).isFalse());
        verify(client, times(5)).series(any(), any(), any());
    }

    @Test
    void clientErrorsDoNotOpenCircuit() {
        loadRule();
        MarketClient client = mock(MarketClient.class);
        when(client.series(any(), any(), any())).thenThrow(error(404));
        MarketData data = new MarketData(client);

        for (int i = 0; i < 8; i++) {
            assertThatThrownBy(() -> data.series("ZZZZ", d, d))
                    .isNotInstanceOf(MarketData.MarketUnavailableException.class);
        }
        verify(client, times(8)).series(any(), any(), any());
    }
}
