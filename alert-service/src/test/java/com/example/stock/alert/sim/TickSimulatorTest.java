package com.example.stock.alert.sim;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class TickSimulatorTest {

    /** 走 n 跳，返回对数偏离 ln(p/锚点) 的最大绝对值 */
    private static double maxDeviation(double kappa, int n) {
        Random r = new Random(42);
        double p = 100;
        double max = 0;
        for (int i = 0; i < n; i++) {
            p = TickSimulator.next(p, 100, 0.002, kappa, r.nextGaussian());
            assertThat(p).isPositive();
            max = Math.max(max, Math.abs(Math.log(p / 100)));
        }
        return max;
    }

    @Test
    void meanReversionKeepsPriceNearAnchor() {
        // 一天的跳数（每秒一跳）：长期标准差约 σ/√(2κ) ≈ 4.5%，8 万跳里最大偏离也在 25% 以内
        assertThat(maxDeviation(0.001, 86_400)).isLessThan(0.25);
    }

    @Test
    void pureRandomWalkDriftsFar() {
        // 对照：κ = 0 是纯随机游走，标准差随 √n 增长（8 万跳约 59%），这就是改成均值回归的原因
        assertThat(maxDeviation(0, 86_400)).isGreaterThan(maxDeviation(0.001, 86_400));
    }
}
