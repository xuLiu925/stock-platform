package com.example.stock.backtest.strategy;

import com.example.stock.backtest.engine.Strategy;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class StrategyRegistryTest {

    private final StrategyRegistry registry = new StrategyRegistry(
            List.of(new MaCrossStrategy(), new BollingerStrategy(), new BuyAndHoldStrategy()));

    @Test
    void findsStrategiesByName() {
        assertThat(registry.find("ma_cross")).isPresent();
        assertThat(registry.find("nope")).isEmpty();
        assertThat(registry.all()).extracting(Strategy::name).containsExactly("bollinger", "buy_hold", "ma_cross");
    }

    @Test
    void userParamsOverrideDefaults() {
        Map<String, Double> p = StrategyRegistry.mergeParams(new MaCrossStrategy(), Map.of("short", 10.0));
        assertThat(p).containsEntry("short", 10.0).containsEntry("long", 60.0);
    }

    @Test
    void unknownParamIsRejected() {
        assertThatThrownBy(() -> StrategyRegistry.mergeParams(new MaCrossStrategy(), Map.of("fast", 5.0)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("fast");
    }

    @Test
    void invalidParamValuesAreRejected() {
        MaCrossStrategy ma = new MaCrossStrategy();
        assertThatThrownBy(() -> ma.create(Map.of("short", 60.0, "long", 20.0)))
                .hasMessageContaining("short 必须小于 long");
        assertThatThrownBy(() -> ma.create(Map.of("short", 5.5, "long", 20.0)))
                .hasMessageContaining("整数");
        assertThatThrownBy(() -> new BollingerStrategy().create(Map.of("period", 20.0, "k", 9.0)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void duplicateNamesFailFast() {
        assertThatThrownBy(() -> new StrategyRegistry(List.of(new MaCrossStrategy(), new MaCrossStrategy())))
                .isInstanceOf(IllegalStateException.class);
    }
}
