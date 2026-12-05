package com.example.stock.backtest.strategy;

import com.example.stock.backtest.engine.Strategy;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Spring 把所有 Strategy Bean 注入进来，按名称建索引。新增策略不用改这里，也不用写 if/else 或 switch。
 */
@Component
public class StrategyRegistry {

    private final Map<String, Strategy> byName;

    public StrategyRegistry(List<Strategy> strategies) {
        this.byName = strategies.stream().collect(Collectors.toMap(Strategy::name, Function.identity(),
                (a, b) -> {
                    throw new IllegalStateException("duplicate strategy name: " + a.name());
                }, TreeMap::new));
    }

    public Optional<Strategy> find(String name) {
        return Optional.ofNullable(byName.get(name));
    }

    public List<Strategy> all() {
        return List.copyOf(byName.values());
    }

    /** 默认参数 + 用户参数（用户参数覆盖默认值）；不认识的参数名直接报错，避免拼错了却悄悄用默认值 */
    public static Map<String, Double> mergeParams(Strategy strategy, Map<String, Double> userParams) {
        Map<String, Double> merged = new HashMap<>(strategy.defaultParams());
        if (userParams != null) {
            for (Map.Entry<String, Double> e : userParams.entrySet()) {
                if (!merged.containsKey(e.getKey())) {
                    throw new IllegalArgumentException("策略 " + strategy.name() + " 没有参数 " + e.getKey()
                            + "，可用参数：" + strategy.defaultParams().keySet());
                }
                merged.put(e.getKey(), e.getValue());
            }
        }
        return new TreeMap<>(merged);
    }
}
