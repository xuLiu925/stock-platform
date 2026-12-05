package com.example.stock.backtest.strategy;

import com.example.stock.backtest.engine.PriceSeries;
import com.example.stock.backtest.engine.Signal;
import com.example.stock.backtest.engine.SignalGenerator;
import com.example.stock.backtest.engine.Strategy;
import org.springframework.stereotype.Component;

import java.util.Map;

/** 布林带均值回归：跌破下轨买入，回到中轨卖出，其余时间保持不变。 */
@Component
public class BollingerStrategy implements Strategy {

    @Override
    public String name() {
        return "bollinger";
    }

    @Override
    public String description() {
        return "布林带均值回归：收盘价跌破下轨买入，回到中轨以上卖出";
    }

    @Override
    public Map<String, Double> defaultParams() {
        return Map.of("period", 20.0, "k", 2.0);
    }

    @Override
    public SignalGenerator create(Map<String, Double> params) {
        int period = Params.intParam(params, "period", 5, 250);
        double k = Params.doubleParam(params, "k", 0.5, 5);
        return new SignalGenerator() {
            @Override
            public int warmupBars() {
                return period;
            }

            @Override
            public Signal onBar(PriceSeries s) {
                double mid = s.sma(period);
                if (Double.isNaN(mid)) {
                    return Signal.HOLD;
                }
                double close = s.latest();
                if (close < mid - k * s.std(period)) {
                    return Signal.LONG;
                }
                if (close > mid) {
                    return Signal.FLAT;
                }
                return Signal.HOLD;
            }
        };
    }
}
