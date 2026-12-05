package com.example.stock.backtest.engine;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * 收益指标。
 *
 * @param totalReturn  总收益率，0.25 表示 +25%
 * @param annualReturn 年化收益率（按自然日折算：(1 + 总收益)^(365.25 / 天数) − 1）
 * @param maxDrawdown  最大回撤（正数），从历史最高点到之后最低点的跌幅
 * @param sharpe       夏普比率：日收益均值 / 日收益标准差 × √252，无风险利率按 0；波动为 0 时为 null
 * @param volatility   年化波动率
 */
public record Metrics(double totalReturn, double annualReturn, double maxDrawdown,
                      LocalDate drawdownPeak, LocalDate drawdownTrough, Double sharpe, double volatility) {

    private static final int TRADING_DAYS = 252;

    public static Metrics of(EquityCurve curve) {
        double[] eq = curve.equity();
        List<LocalDate> dates = curve.dates();
        double total = eq[eq.length - 1] / eq[0] - 1;

        long days = ChronoUnit.DAYS.between(dates.get(0), dates.get(dates.size() - 1));
        double annual = days > 0 ? Math.pow(1 + total, 365.25 / days) - 1 : 0;

        double peak = eq[0];
        int peakIdx = 0;
        double maxDd = 0;
        int ddPeak = 0;
        int ddTrough = 0;
        for (int i = 1; i < eq.length; i++) {
            if (eq[i] > peak) {
                peak = eq[i];
                peakIdx = i;
            }
            double dd = 1 - eq[i] / peak;
            if (dd > maxDd) {
                maxDd = dd;
                ddPeak = peakIdx;
                ddTrough = i;
            }
        }

        double mean = 0;
        int m = eq.length - 1;
        for (int i = 1; i < eq.length; i++) {
            mean += eq[i] / eq[i - 1] - 1;
        }
        Double sharpe = null;
        double vol = 0;
        if (m > 1) {
            mean /= m;
            double sq = 0;
            for (int i = 1; i < eq.length; i++) {
                double r = eq[i] / eq[i - 1] - 1 - mean;
                sq += r * r;
            }
            double std = Math.sqrt(sq / (m - 1));
            vol = std * Math.sqrt(TRADING_DAYS);
            if (std > 1e-12) {
                sharpe = mean / std * Math.sqrt(TRADING_DAYS);
            }
        }
        return new Metrics(total, annual, maxDd,
                maxDd > 0 ? dates.get(ddPeak) : null, maxDd > 0 ? dates.get(ddTrough) : null, sharpe, vol);
    }
}
