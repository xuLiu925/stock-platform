package com.example.stock.common;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class PriceMath {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private PriceMath() {
    }

    /**
     * 涨跌幅（%，保留 2 位）。拆股当天前收盘价要除以拆股比例，否则会出现假的暴跌
     * （AAPL 2020-08-31 一拆四：前收 499.23、收 129.04，实际涨 3.39%）。
     *
     * @return 没有前收盘价时返回 null
     */
    public static BigDecimal changePct(BigDecimal close, BigDecimal prevClose, BigDecimal splitRatio) {
        if (close == null || prevClose == null || prevClose.signum() == 0) {
            return null;
        }
        BigDecimal prev = prevClose;
        if (splitRatio != null && splitRatio.signum() > 0) {
            prev = prev.divide(splitRatio, 8, RoundingMode.HALF_UP);
        }
        return close.subtract(prev).multiply(HUNDRED).divide(prev, 2, RoundingMode.HALF_UP);
    }
}
