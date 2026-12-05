package com.example.stock.backtest.strategy;

import com.example.stock.backtest.engine.PriceSeries;
import com.example.stock.backtest.engine.Signal;
import com.example.stock.backtest.engine.SignalGenerator;
import com.example.stock.backtest.engine.Strategy;
import org.springframework.stereotype.Component;

import java.util.Map;

/** 买入持有。也作为每份报告的基准：策略跑不赢它，说明择时没有带来价值。 */
@Component
public class BuyAndHoldStrategy implements Strategy {

    public static final String NAME = "buy_hold";

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String description() {
        return "买入持有（基准）";
    }

    @Override
    public Map<String, Double> defaultParams() {
        return Map.of();
    }

    @Override
    public SignalGenerator create(Map<String, Double> params) {
        return new SignalGenerator() {
            @Override
            public int warmupBars() {
                return 0;
            }

            @Override
            public Signal onBar(PriceSeries s) {
                return Signal.LONG;
            }
        };
    }
}
