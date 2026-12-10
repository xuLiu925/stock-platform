package com.example.stock.alert.sim;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class TickSimulatorTest {

    @Test
    void geometricWalkStaysPositiveAndCentered() {
        Random r = new Random(42);
        double p = 100;
        double min = p;
        for (int i = 0; i < 100_000; i++) {
            p = TickSimulator.next(p, 0.002, r.nextGaussian());
            min = Math.min(min, p);
        }
        assertThat(min).isPositive();
        // 10 万跳、每跳 0.2%：对数价格的标准差约 0.63，结果落在 100 * e^(±3σ) 之内
        assertThat(p).isBetween(100 * Math.exp(-1.9), 100 * Math.exp(1.9));
    }
}
