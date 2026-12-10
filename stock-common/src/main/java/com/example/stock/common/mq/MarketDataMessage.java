package com.example.stock.common.mq;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * 采集服务 → 行情服务的消息：一只股票一次采集的结果（不复权日线 + 拆股分红），Topic {@link #TOPIC}。
 * <p>
 * 采集服务只负责取数，日线、拆股分红表归行情服务，由行情服务消费这条消息后写库、清缓存、重建排行。
 * 写入是 upsert，同一条消息重复消费结果一样，所以不需要额外的去重表。
 * <p>
 * 消息契约放在 stock-common：两边用同一个类，字段改动在编译期就能发现。
 * 改字段要兼容（只加字段，不删不改名），因为升级期间两边可能是不同版本。
 *
 * @param batchId 采集批次号（排查用）
 * @param taskId  collect_task_log 的 ID（排查用）
 * @param source  实际成功的数据源（yahoo / sina）
 */
public record MarketDataMessage(String batchId, long taskId, long stockId, String symbol, String source,
                                List<Bar> bars, List<Action> actions) {

    public static final String TOPIC = "market-data";

    public MarketDataMessage {
        bars = bars == null ? List.of() : List.copyOf(bars);
        actions = actions == null ? List.of() : List.copyOf(actions);
    }

    public record Bar(LocalDate date, BigDecimal open, BigDecimal high, BigDecimal low,
                      BigDecimal close, long volume) {
    }

    /** type: SPLIT / DIVIDEND */
    public record Action(LocalDate date, String type, BigDecimal value) {
    }
}
