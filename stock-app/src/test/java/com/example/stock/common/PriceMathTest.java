package com.example.stock.common;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class PriceMathTest {

    private static BigDecimal d(String v) {
        return v == null ? null : new BigDecimal(v);
    }

    @Test
    void normalDay() {
        assertThat(PriceMath.changePct(d("110"), d("100"), null)).isEqualByComparingTo("10.00");
    }

    @Test
    void splitDayIsNotAFakeCrash() {
        // AAPL 2020-08-31 一拆四：前收 499.23，当天收 129.04，实际涨 3.39%
        assertThat(PriceMath.changePct(d("129.04"), d("499.23"), d("4"))).isEqualByComparingTo("3.39");
    }

    @Test
    void noPrevCloseGivesNull() {
        assertThat(PriceMath.changePct(d("100"), null, null)).isNull();
    }
}
