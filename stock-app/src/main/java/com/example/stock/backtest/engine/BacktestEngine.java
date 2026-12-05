package com.example.stock.backtest.engine;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 单只股票的日线回测。纯计算，不依赖 Spring 和数据库，方便单元测试。
 * <p>
 * 规则：
 * <ul>
 *   <li>第 t 天收盘后产生信号，第 t+1 天按<b>开盘价</b>成交（收盘后才知道收盘价，不能按当天收盘价成交）。</li>
 *   <li>只做多，不加杠杆，按整股成交；买入用全部可用现金。</li>
 *   <li>买入价 = 开盘价 × (1 + 滑点)，卖出价 = 开盘价 × (1 − 滑点)；手续费按成交额收取。</li>
 *   <li>价格用不复权原始价成交；拆股当天持股数 × 拆股比例（不足 1 股的部分按开盘价折现），
 *       除息日按持股数把分红计入现金。信号用后复权价计算，避免拆股造成的价格跳空触发假信号。</li>
 * </ul>
 */
public final class BacktestEngine {

    private BacktestEngine() {
    }

    /**
     * @param bars    按日期升序；可以包含回测开始日之前的数据（用于指标预热）
     * @param actions 拆股和分红，顺序不限
     */
    public static SymbolResult run(String symbol, List<Bar> bars, List<CorpAction> actions,
                                   SignalGenerator generator, BacktestParams p) {
        int n = bars.size();
        int startIdx = -1;
        int endIdx = -1;
        for (int i = 0; i < n; i++) {
            LocalDate d = bars.get(i).date();
            if (startIdx < 0 && !d.isBefore(p.start())) {
                startIdx = i;
            }
            if (!d.isAfter(p.end())) {
                endIdx = i;
            }
        }
        if (startIdx < 0 || endIdx < startIdx) {
            throw new NoDataException(symbol + " 在 " + p.start() + " ~ " + p.end() + " 没有行情数据");
        }

        Map<LocalDate, List<CorpAction>> actionsByDate = new HashMap<>();
        for (CorpAction a : actions) {
            actionsByDate.computeIfAbsent(a.date(), k -> new ArrayList<>()).add(a);
        }
        PriceSeries series = new PriceSeries(adjustedCloses(bars, endIdx + 1, actionsByDate));

        double cash = p.initialCash();
        long shares = 0;
        Signal pending = null;
        OpenTrade openTrade = null;
        List<Trade> trades = new ArrayList<>();
        List<LocalDate> dates = new ArrayList<>(endIdx - startIdx + 1);
        double[] equity = new double[endIdx - startIdx + 1];

        for (int i = 0; i <= endIdx; i++) {
            Bar bar = bars.get(i);
            series.advanceTo(i);

            if (i >= startIdx) {
                // 1. 开盘前：拆股、分红生效
                for (CorpAction a : actionsByDate.getOrDefault(bar.date(), List.of())) {
                    if (shares == 0) {
                        continue;
                    }
                    if (a.type() == CorpAction.Type.SPLIT) {
                        double exact = shares * a.value();
                        long whole = (long) Math.floor(exact + 1e-9);
                        double cashInLieu = (exact - whole) * bar.open();
                        cash += cashInLieu;
                        openTrade.income += cashInLieu;
                        shares = whole;
                    } else {
                        double dividend = shares * a.value();
                        cash += dividend;
                        openTrade.income += dividend;
                    }
                }

                // 2. 开盘：执行昨天收盘后的信号
                if (pending == Signal.LONG && shares == 0) {
                    double price = bar.open() * (1 + p.slippageRate());
                    long qty = (long) Math.floor(cash / (price * (1 + p.feeRate())));
                    if (qty > 0) {
                        double cost = qty * price;
                        double fee = cost * p.feeRate();
                        cash -= cost + fee;
                        shares = qty;
                        openTrade = new OpenTrade(bar.date(), price, cost + fee);
                    }
                } else if (pending == Signal.FLAT && shares > 0) {
                    double price = bar.open() * (1 - p.slippageRate());
                    double proceeds = shares * price;
                    double fee = proceeds * p.feeRate();
                    cash += proceeds - fee;
                    trades.add(openTrade.close(symbol, bar.date(), price, shares, proceeds - fee, false));
                    shares = 0;
                    openTrade = null;
                }
                pending = null;

                // 3. 收盘：记录总资产
                dates.add(bar.date());
                equity[i - startIdx] = cash + shares * bar.close();
            }

            // 4. 收盘后：策略产生信号（预热期也调用，让有状态的策略把指标算起来）
            Signal signal = generator.onBar(series);
            if (i >= startIdx && i < endIdx && signal != Signal.HOLD) {
                pending = signal;
            }
        }

        if (shares > 0) {
            Bar last = bars.get(endIdx);
            trades.add(openTrade.close(symbol, last.date(), last.close(), shares, shares * last.close(), true));
        }
        return new SymbolResult(symbol, p.initialCash(), new EquityCurve(dates, equity), trades);
    }

    /**
     * 后复权收盘价：adj[t] = close[t] × factor[t]，factor 从第一根 K 线的 1 开始，
     * 只在除权除息日更新（拆股乘以比例；分红乘以 前收 / (前收 − 分红)），因此只用到当天及以前的信息。
     */
    static double[] adjustedCloses(List<Bar> bars, int count, Map<LocalDate, List<CorpAction>> actionsByDate) {
        double[] adj = new double[count];
        double factor = 1.0;
        for (int i = 0; i < count; i++) {
            Bar bar = bars.get(i);
            if (i > 0) {
                double prevClose = bars.get(i - 1).close();
                for (CorpAction a : actionsByDate.getOrDefault(bar.date(), List.of())) {
                    if (a.type() == CorpAction.Type.SPLIT && a.value() > 0) {
                        factor *= a.value();
                    } else if (a.type() == CorpAction.Type.DIVIDEND && a.value() > 0 && a.value() < prevClose) {
                        factor *= prevClose / (prevClose - a.value());
                    }
                }
            }
            adj[i] = bar.close() * factor;
        }
        return adj;
    }

    /** 持仓中的交易：记录买入信息和持有期间的收入（分红、拆股零股折现） */
    private static final class OpenTrade {
        final LocalDate entryDate;
        final double entryPrice;
        final double totalCost;
        double income;

        OpenTrade(LocalDate entryDate, double entryPrice, double totalCost) {
            this.entryDate = entryDate;
            this.entryPrice = entryPrice;
            this.totalCost = totalCost;
        }

        Trade close(String symbol, LocalDate exitDate, double exitPrice, long shares, double netProceeds, boolean open) {
            double pnl = netProceeds + income - totalCost;
            return new Trade(symbol, entryDate, entryPrice, exitDate, exitPrice, shares, pnl, pnl / totalCost, open);
        }
    }
}
