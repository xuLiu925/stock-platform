package com.example.stock.market.ingest;

import com.example.stock.market.mapper.StockDailyMapper;
import com.example.stock.rank.RankService;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.mockito.Mockito.after;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 一个批次的 20 条消息只触发一次排行重建 */
class RankRebuildSchedulerTest {

    @Test
    void burstOfRequestsRebuildsOnce() throws InterruptedException {
        StockDailyMapper mapper = mock(StockDailyMapper.class);
        RankService rank = mock(RankService.class);
        LocalDate day = LocalDate.of(2026, 12, 9);
        when(mapper.selectMaxTradeDate()).thenReturn(day);
        RankRebuildScheduler scheduler = new RankRebuildScheduler(mapper, rank);
        try {
            for (int i = 0; i < 20; i++) {
                scheduler.request();
                Thread.sleep(50);   // 消息陆续到达，间隔小于防抖时间
            }
            verify(rank, after(1000).never()).rebuild(day);   // 最后一条之后还没安静够 3 秒
            verify(rank, timeout(4000).times(1)).rebuild(day);
            verify(rank, after(1000).times(1)).rebuild(day);   // 不会再多重建
        } finally {
            scheduler.shutdown();
        }
    }
}
