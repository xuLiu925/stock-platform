package com.example.stock.backtest.engine;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

/** 把多只股票各自的资产曲线合并成组合曲线（资金平均分配，之后不再调仓）。 */
public final class Portfolio {

    private Portfolio() {
    }

    /**
     * 按日期并集合并。某只股票在某天没有数据（停牌、还没上市）时沿用它前一天的资产；
     * 第一天之前按它的初始资金计算（现金未投入）。
     */
    public static EquityCurve merge(List<SymbolResult> results) {
        TreeSet<LocalDate> all = new TreeSet<>();
        for (SymbolResult r : results) {
            all.addAll(r.curve().dates());
        }
        List<LocalDate> dates = new ArrayList<>(all);
        double[] total = new double[dates.size()];
        for (SymbolResult r : results) {
            List<LocalDate> d = r.curve().dates();
            double[] eq = r.curve().equity();
            int j = 0;
            double last = r.initialCash();
            for (int i = 0; i < dates.size(); i++) {
                if (j < d.size() && d.get(j).equals(dates.get(i))) {
                    last = eq[j++];
                }
                total[i] += last;
            }
        }
        return new EquityCurve(dates, total);
    }
}
