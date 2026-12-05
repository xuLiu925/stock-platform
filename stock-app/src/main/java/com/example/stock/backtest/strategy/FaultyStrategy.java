package com.example.stock.backtest.strategy;

import com.example.stock.backtest.engine.PriceSeries;
import com.example.stock.backtest.engine.Signal;
import com.example.stock.backtest.engine.SignalGenerator;
import com.example.stock.backtest.engine.Strategy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 故障演练专用，默认不注册（stock.backtest.fault-strategy-enabled=true 才有）。
 * mode=1：每次都抛异常（演练重试和死信）；mode=2：每根 K 线睡 sleepMs 毫秒（演练执行中途杀进程）。
 */
@Component
@ConditionalOnProperty(prefix = "stock.backtest", name = "fault-strategy-enabled", havingValue = "true")
public class FaultyStrategy implements Strategy {

    @Override
    public String name() {
        return "faulty";
    }

    @Override
    public String description() {
        return "故障演练：mode=1 抛异常，mode=2 变慢";
    }

    @Override
    public Map<String, Double> defaultParams() {
        return Map.of("mode", 1.0, "sleepMs", 5.0);
    }

    @Override
    public SignalGenerator create(Map<String, Double> params) {
        int mode = Params.intParam(params, "mode", 1, 2);
        int sleepMs = Params.intParam(params, "sleepMs", 0, 1000);
        return new SignalGenerator() {
            @Override
            public int warmupBars() {
                return 0;
            }

            @Override
            public Signal onBar(PriceSeries s) {
                if (mode == 1) {
                    throw new IllegalStateException("faulty strategy: injected failure");
                }
                try {
                    Thread.sleep(sleepMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("interrupted", e);
                }
                return Signal.LONG;
            }
        };
    }
}
