package com.example.stock.backtest.strategy;

import com.example.stock.backtest.engine.PriceSeries;
import com.example.stock.backtest.engine.Signal;
import com.example.stock.backtest.engine.SignalGenerator;
import com.example.stock.backtest.engine.Strategy;
import org.springframework.stereotype.Component;

import java.util.Map;

/** 双均线：短期均线在长期均线之上持有，否则空仓。趋势跟随，震荡市会来回止损。 */
@Component
public class MaCrossStrategy implements Strategy {

    @Override
    public String name() {
        return "ma_cross";
    }

    @Override
    public String description() {
        return "双均线：短均线 > 长均线时持有，否则空仓";
    }

    @Override
    public Map<String, Double> defaultParams() {
        return Map.of("short", 20.0, "long", 60.0);
    }

    @Override
    public SignalGenerator create(Map<String, Double> params) {
        int shortN = Params.intParam(params, "short", 2, 250);
        int longN = Params.intParam(params, "long", 3, 500);
        if (shortN >= longN) {
            throw new IllegalArgumentException("short 必须小于 long");
        }
        return new SignalGenerator() {
            @Override
            public int warmupBars() {
                return longN;
            }

            @Override
            public Signal onBar(PriceSeries s) {
                double fast = s.sma(shortN);
                double slow = s.sma(longN);
                if (Double.isNaN(slow)) {
                    return Signal.FLAT;
                }
                return fast > slow ? Signal.LONG : Signal.FLAT;
            }
        };
    }
}
