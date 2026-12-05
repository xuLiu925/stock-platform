package com.example.stock.market.service;

import com.example.stock.market.entity.DailyRow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class DailyQueryServiceTest {

    private static DailyRow row(String close, String prev, String split) {
        DailyRow r = new DailyRow();
        r.setClosePrice(new BigDecimal(close));
        r.setPrevClose(prev == null ? null : new BigDecimal(prev));
        r.setSplitRatio(split == null ? null : new BigDecimal(split));
        return r;
    }

    @Test
    void normalDay() {
        assertThat(DailyQueryService.changePct(row("110", "100", null))).isEqualByComparingTo("10.00");
    }

    @Test
    void splitDayIsNotAFakeCrash() {
        // AAPL 2020-08-31 一拆四：前收 499.23，当天收 129.04，实际涨 3.39%
        assertThat(DailyQueryService.changePct(row("129.04", "499.23", "4"))).isEqualByComparingTo("3.39");
    }

    @Test
    void noPrevCloseGivesNull() {
        assertThat(DailyQueryService.changePct(row("100", null, null))).isNull();
    }
}
