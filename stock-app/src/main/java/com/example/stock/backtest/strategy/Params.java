package com.example.stock.backtest.strategy;

import java.util.Map;

final class Params {

    private Params() {
    }

    static int intParam(Map<String, Double> params, String key, int min, int max) {
        Double v = params.get(key);
        if (v == null || v != Math.floor(v) || v < min || v > max) {
            throw new IllegalArgumentException(key + " 必须是 " + min + " 到 " + max + " 之间的整数");
        }
        return v.intValue();
    }

    static double doubleParam(Map<String, Double> params, String key, double min, double max) {
        Double v = params.get(key);
        if (v == null || v.isNaN() || v < min || v > max) {
            throw new IllegalArgumentException(key + " 必须在 " + min + " 到 " + max + " 之间");
        }
        return v;
    }
}
