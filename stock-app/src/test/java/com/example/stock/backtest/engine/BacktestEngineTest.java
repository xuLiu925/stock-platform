package com.example.stock.backtest.engine;

import com.example.stock.backtest.strategy.BuyAndHoldStrategy;
import com.example.stock.backtest.strategy.MaCrossStrategy;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class BacktestEngineTest {

    private static final LocalDate D0 = LocalDate.of(2024, 1, 2);

    /** 生成连续日期的 K 线：开盘价 opens[i]、收盘价 closes[i] */
    private static List<Bar> bars(double[] opens, double[] closes) {
        List<Bar> list = new ArrayList<>();
        for (int i = 0; i < opens.length; i++) {
            list.add(new Bar(D0.plusDays(i), opens[i], Math.max(opens[i], closes[i]), Math.min(opens[i], closes[i]),
                    closes[i], 1000));
        }
        return list;
    }

    private static BacktestParams params(double cash, double fee, double slip, int days) {
        return new BacktestParams(cash, fee, slip, D0, D0.plusDays(days - 1));
    }

    private static SignalGenerator buyHold() {
        return new BuyAndHoldStrategy().create(Map.of());
    }

    @Test
    void signalOnCloseExecutesNextOpen() {
        List<Bar> b = bars(new double[]{10, 11, 12}, new double[]{10.5, 11.5, 13});
        SymbolResult r = BacktestEngine.run("T", b, List.of(), buyHold(), params(1000, 0, 0, 3));

        // 第 1 天收盘出信号，第 2 天开盘 11 元买入 90 股，剩 10 元
        assertThat(r.curve().equity()).containsExactly(1000, 10 + 90 * 11.5, 10 + 90 * 13);
        Trade t = r.trades().get(0);
        assertThat(t.entryDate()).isEqualTo(D0.plusDays(1));
        assertThat(t.shares()).isEqualTo(90);
        assertThat(t.open()).isTrue();
    }

    @Test
    void feeAndSlippageReduceShares() {
        List<Bar> b = bars(new double[]{10, 10, 10}, new double[]{10, 10, 10});
        SymbolResult r = BacktestEngine.run("T", b, List.of(), buyHold(), params(1000, 0.01, 0.01, 3));

        // 买入价 10.1，每股含手续费 10.201，最多 98 股
        assertThat(r.trades().get(0).shares()).isEqualTo(98);
        double cash = 1000 - 98 * 10.1 * 1.01;
        assertThat(r.curve().last()).isCloseTo(cash + 98 * 10, within(1e-9));
    }

    @Test
    void strategyCannotSeeFutureBars() {
        SignalGenerator cheater = new SignalGenerator() {
            @Override
            public int warmupBars() {
                return 0;
            }

            @Override
            public Signal onBar(PriceSeries s) {
                s.close(s.size()); // 偷看下一根
                return Signal.LONG;
            }
        };
        List<Bar> b = bars(new double[]{10, 11}, new double[]{10, 11});
        assertThatThrownBy(() -> BacktestEngine.run("T", b, List.of(), cheater, params(1000, 0, 0, 2)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("look-ahead");
    }

    @Test
    void splitMultipliesSharesAndKeepsEquityContinuous() {
        // 第 3 天 1 拆 4，原始价从 100 变成 25
        List<Bar> b = bars(new double[]{100, 100, 25, 25}, new double[]{100, 100, 25, 26});
        List<CorpAction> split = List.of(new CorpAction(D0.plusDays(2), CorpAction.Type.SPLIT, 4));
        SymbolResult r = BacktestEngine.run("T", b, split, buyHold(), params(1000, 0, 0, 4));

        assertThat(r.curve().equity()).containsExactly(1000, 1000, 1000, 1040);
        assertThat(r.trades().get(0).shares()).isEqualTo(40);
    }

    @Test
    void fractionalSplitPaysCashInLieu() {
        // 3 股遇到 1.5 倍拆分 → 4 股，剩下 0.5 股按开盘价 20 折现
        List<Bar> b = bars(new double[]{30, 30, 20}, new double[]{30, 30, 20});
        List<CorpAction> split = List.of(new CorpAction(D0.plusDays(2), CorpAction.Type.SPLIT, 1.5));
        SymbolResult r = BacktestEngine.run("T", b, split, buyHold(), params(90, 0, 0, 3));

        assertThat(r.trades().get(0).shares()).isEqualTo(4);
        assertThat(r.curve().last()).isCloseTo(10 + 4 * 20, within(1e-9));
    }

    @Test
    void dividendGoesToCash() {
        List<Bar> b = bars(new double[]{10, 10, 9.5}, new double[]{10, 10, 9.5});
        List<CorpAction> div = List.of(new CorpAction(D0.plusDays(2), CorpAction.Type.DIVIDEND, 0.5));
        SymbolResult r = BacktestEngine.run("T", b, div, buyHold(), params(1000, 0, 0, 3));

        // 100 股 × 0.5 分红 = 50；股价除息后 9.5，总资产不变
        assertThat(r.curve().last()).isCloseTo(1000, within(1e-9));
        assertThat(r.trades().get(0).pnl()).isCloseTo(0, within(1e-9));
    }

    @Test
    void adjustedClosesHaveNoSplitGap() {
        List<Bar> b = bars(new double[]{100, 100, 25}, new double[]{100, 100, 25});
        double[] adj = BacktestEngine.adjustedCloses(b, 3,
                Map.of(D0.plusDays(2), List.of(new CorpAction(D0.plusDays(2), CorpAction.Type.SPLIT, 4))));
        assertThat(adj).containsExactly(100, 100, 100);
    }

    @Test
    void warmupBarsBeforeStartFeedIndicators() {
        // 前 5 天在回测开始日之前，只用于计算均线；从第 6 天开始回测
        double[] px = {10, 10, 10, 10, 10, 11, 12, 13, 14, 15};
        List<Bar> b = bars(px, px);
        BacktestParams p = new BacktestParams(1000, 0, 0, D0.plusDays(5), D0.plusDays(9));
        SignalGenerator ma = new MaCrossStrategy().create(Map.of("short", 2.0, "long", 5.0));
        SymbolResult r = BacktestEngine.run("T", b, List.of(), ma, p);

        assertThat(r.curve().dates()).hasSize(5).first().isEqualTo(D0.plusDays(5));
        // 第 6 天收盘短均线已上穿，第 7 天开盘买入
        assertThat(r.trades().get(0).entryDate()).isEqualTo(D0.plusDays(6));
    }

    @Test
    void sellOnFlatSignalRecordsClosedTrade() {
        double[] px = {10, 12, 14, 13, 11, 9, 8};
        List<Bar> b = bars(px, px);
        SignalGenerator ma = new MaCrossStrategy().create(Map.of("short", 1.0 + 1, "long", 3.0));
        SymbolResult r = BacktestEngine.run("T", b, List.of(), ma, params(1000, 0, 0, 7));

        Trade closed = r.trades().stream().filter(t -> !t.open()).findFirst().orElseThrow();
        assertThat(closed.exitDate()).isAfter(closed.entryDate());
        assertThat(closed.pnl()).isCloseTo(closed.shares() * (closed.exitPrice() - closed.entryPrice()), within(1e-9));
    }

    @Test
    void noBarsInRangeIsNoDataError() {
        List<Bar> b = bars(new double[]{10}, new double[]{10});
        BacktestParams p = new BacktestParams(1000, 0, 0, D0.plusDays(10), D0.plusDays(20));
        assertThatThrownBy(() -> BacktestEngine.run("T", b, List.of(), buyHold(), p))
                .isInstanceOf(NoDataException.class);
    }
}
