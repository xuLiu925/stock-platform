package com.example.stock.backtest.engine;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class MetricsTest {

    private static final LocalDate D0 = LocalDate.of(2024, 1, 1);

    @Test
    void totalReturnAndMaxDrawdown() {
        EquityCurve c = new EquityCurve(List.of(D0, D0.plusDays(1), D0.plusDays(2), D0.plusDays(3)),
                new double[]{100, 120, 90, 135});
        Metrics m = Metrics.of(c);

        assertThat(m.totalReturn()).isCloseTo(0.35, within(1e-12));
        assertThat(m.maxDrawdown()).isCloseTo(0.25, within(1e-12));
        assertThat(m.drawdownPeak()).isEqualTo(D0.plusDays(1));
        assertThat(m.drawdownTrough()).isEqualTo(D0.plusDays(2));
    }

    @Test
    void flatCurveHasNoSharpe() {
        EquityCurve c = new EquityCurve(List.of(D0, D0.plusDays(1), D0.plusDays(2)), new double[]{100, 100, 100});
        Metrics m = Metrics.of(c);
        assertThat(m.sharpe()).isNull();
        assertThat(m.maxDrawdown()).isZero();
        assertThat(m.drawdownPeak()).isNull();
    }

    @Test
    void annualReturnOverOneYearEqualsTotal() {
        EquityCurve c = new EquityCurve(List.of(D0, D0.plusDays(365)), new double[]{100, 110});
        // 365 天 ≈ 0.9993 年，年化略高于 10%
        assertThat(Metrics.of(c).annualReturn()).isCloseTo(0.10, within(0.001));
    }

    @Test
    void portfolioForwardFillsMissingDays() {
        SymbolResult a = new SymbolResult("A", 100,
                new EquityCurve(List.of(D0, D0.plusDays(1), D0.plusDays(2)), new double[]{100, 110, 120}), List.of());
        SymbolResult b = new SymbolResult("B", 100,
                new EquityCurve(List.of(D0.plusDays(1)), new double[]{90}), List.of());
        EquityCurve p = Portfolio.merge(List.of(a, b));

        assertThat(p.equity()).containsExactly(200, 200, 210);
    }
}
