package com.example.stock.common;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class MarketClockTest {

    private static Clock at(String utc) {
        return Clock.fixed(Instant.parse(utc), ZoneOffset.UTC);
    }

    @Test
    void beforeDataReadyUsesPreviousDay() {
        // 2026-12-04 是周五；UTC 21:00 = 美东 16:00（冬令时 UTC-5），刚收盘，数据还没准备好
        assertThat(MarketClock.lastClosedSession(at("2026-12-04T21:00:00Z"))).isEqualTo(LocalDate.of(2026, 12, 3));
    }

    @Test
    void afterDataReadyUsesToday() {
        assertThat(MarketClock.lastClosedSession(at("2026-12-05T03:01:00Z"))).isEqualTo(LocalDate.of(2026, 12, 4));
    }

    @Test
    void weekendFallsBackToFriday() {
        assertThat(MarketClock.lastClosedSession(at("2026-12-06T15:00:00Z"))).isEqualTo(LocalDate.of(2026, 12, 4));
    }

    @Test
    void mondayMorningFallsBackToFriday() {
        assertThat(MarketClock.lastClosedSession(at("2026-12-07T12:00:00Z"))).isEqualTo(LocalDate.of(2026, 12, 4));
    }

    @Test
    void daylightSavingTimeUsesUtcMinus4() {
        // 7 月是夏令时 UTC-4：UTC 02:01 = 美东前一天 22:01，数据已可用；同一时刻按冬令时算还不到 22:00
        assertThat(MarketClock.lastClosedSession(at("2026-07-09T02:01:00Z"))).isEqualTo(LocalDate.of(2026, 7, 8));
        assertThat(MarketClock.lastClosedSession(at("2026-07-09T01:59:00Z"))).isEqualTo(LocalDate.of(2026, 7, 7));
    }
}
