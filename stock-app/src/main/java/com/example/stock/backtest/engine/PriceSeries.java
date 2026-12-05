package com.example.stock.backtest.engine;

/**
 * 策略能看到的价格序列（后复权收盘价）。
 * <p>
 * 防未来数据：引擎每处理一根 K 线才把游标往后移一格，策略访问游标之后的数据直接抛异常。
 * 这样“用了明天的价格”这类 bug 在单元测试里就会暴露，而不是变成一份好看的假报告。
 * <p>
 * 为什么用后复权：后复权价 = 原始价 × 截至当天累计的复权因子，只用到当天及以前的拆股/分红；
 * 前复权要用“以后发生的”拆股去调整历史价格，回测时等于提前知道了未来的事件。
 */
public final class PriceSeries {

    private final double[] adjClose;
    private int cursor = -1;

    PriceSeries(double[] adjClose) {
        this.adjClose = adjClose;
    }

    void advanceTo(int index) {
        if (index != cursor + 1) {
            throw new IllegalStateException("cursor must move one bar at a time");
        }
        cursor = index;
    }

    /** 已经可见的 K 线数量 */
    public int size() {
        return cursor + 1;
    }

    public double close(int index) {
        if (index < 0 || index > cursor) {
            throw new IllegalStateException("look-ahead: bar " + index + " is not visible yet (current=" + cursor + ")");
        }
        return adjClose[index];
    }

    public double latest() {
        return close(cursor);
    }

    /** 最近 n 根的简单均线；数据不够返回 NaN */
    public double sma(int n) {
        if (size() < n) {
            return Double.NaN;
        }
        double sum = 0;
        for (int i = cursor - n + 1; i <= cursor; i++) {
            sum += adjClose[i];
        }
        return sum / n;
    }

    /** 最近 n 根的总体标准差；数据不够返回 NaN */
    public double std(int n) {
        double mean = sma(n);
        if (Double.isNaN(mean)) {
            return Double.NaN;
        }
        double sq = 0;
        for (int i = cursor - n + 1; i <= cursor; i++) {
            double d = adjClose[i] - mean;
            sq += d * d;
        }
        return Math.sqrt(sq / n);
    }
}
