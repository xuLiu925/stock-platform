package com.example.stock.common;

import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * 美股市场时间。一律用时区 ID 而不是固定时差：美国和欧洲切换夏令时的日期不同，
 * 一年里有几周美东和德国（服务器所在地）的时差不是 6 小时。
 */
public final class MarketClock {

    public static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    /**
     * 收盘是 16:00，但实测 Yahoo 的当日日线在收盘后 5 个多小时（美东约 21:15）才出现，
     * 所以 22:00 之后才认为当天数据可用。
     */
    private static final LocalTime DATA_READY = LocalTime.of(22, 0);

    private MarketClock() {
    }

    public static LocalDate todayInNewYork(Clock clock) {
        return ZonedDateTime.now(clock).withZoneSameInstant(NEW_YORK).toLocalDate();
    }

    /**
     * 最近一个"已经收盘且数据可用"的交易日。只跳过周末；节假日没有数据，
     * 采集时上游返回空即可，不需要在这里维护节假日表。
     */
    public static LocalDate lastClosedSession(Clock clock) {
        ZonedDateTime now = ZonedDateTime.now(clock).withZoneSameInstant(NEW_YORK);
        LocalDate d = now.toLocalTime().isBefore(DATA_READY) ? now.toLocalDate().minusDays(1) : now.toLocalDate();
        while (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) {
            d = d.minusDays(1);
        }
        return d;
    }
}
