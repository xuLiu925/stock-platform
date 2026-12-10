package com.example.stock.market.ingest;

import com.example.stock.market.mapper.StockDailyMapper;
import com.example.stock.rank.RankService;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * 合并排行重建（防抖）。一个采集批次会发来 20 条消息（一只股票一条），每条都重建一次排行既浪费，
 * 中间结果也不完整（只有一部分股票更新了）。所以每来一条消息就把重建往后推 {@link #DELAY}，
 * 最后一条消息处理完、安静 3 秒后才真正重建一次。
 * <p>
 * 拆服务前是采集批次结束时直接调用重建；拆开后行情服务不知道“一个批次什么时候结束”
 * （消息是并发消费的，发一条“批次结束”消息也可能比数据消息先到），用防抖代替。
 * 只在单个实例内合并；多个实例各自重建一次，结果相同（重建是幂等的）。
 */
@Slf4j
@Component
public class RankRebuildScheduler {

    static final Duration DELAY = Duration.ofSeconds(3);

    private final StockDailyMapper dailyMapper;
    private final RankService rankService;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "rank-rebuild");
        t.setDaemon(true);
        return t;
    });
    private ScheduledFuture<?> pending;

    public RankRebuildScheduler(StockDailyMapper dailyMapper, RankService rankService) {
        this.dailyMapper = dailyMapper;
        this.rankService = rankService;
    }

    public synchronized void request() {
        if (pending != null) {
            pending.cancel(false);
        }
        pending = scheduler.schedule(this::rebuild, DELAY.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** 失败只记日志：排行下次查询时还会按需重建 */
    private void rebuild() {
        try {
            LocalDate latest = dailyMapper.selectMaxTradeDate();
            if (latest != null) {
                rankService.rebuild(latest);
                log.info("rank rebuilt for {} after market data update", latest);
            }
        } catch (RuntimeException e) {
            log.warn("rank rebuild after market data update failed: {}", e.toString());
        }
    }

    @PreDestroy
    void shutdown() {
        scheduler.shutdown();
    }
}
