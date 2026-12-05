package com.example.stock.collect;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.stock.common.BizException;
import com.example.stock.common.ErrorCode;
import com.example.stock.common.MarketClock;
import com.example.stock.config.StockProperties;
import com.example.stock.datasource.HistoryData;
import com.example.stock.datasource.MarketDataSource;
import com.example.stock.datasource.UpstreamException;
import com.example.stock.market.entity.CollectTaskLog;
import com.example.stock.market.entity.Stock;
import com.example.stock.market.mapper.CollectTaskLogMapper;
import com.example.stock.market.mapper.StockDailyMapper;
import com.example.stock.market.service.StockService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * 采集调度：一只股票一个任务，提交到采集线程池异步执行，接口立即返回批次号。
 * 每个任务的状态写入 collect_task_log，可以按批次号查询进度。
 */
@Slf4j
@Service
public class CollectService {

    public static final String BACKFILL = "BACKFILL";
    public static final String DAILY = "DAILY";

    private final MarketDataSource dataSource;
    private final MarketDataWriter writer;
    private final StockService stockService;
    private final StockDailyMapper dailyMapper;
    private final CollectTaskLogMapper taskLogMapper;
    private final ThreadPoolExecutor collectExecutor;
    private final StockProperties props;
    private final Clock clock;

    /** 同一时间只允许一个批次在跑：避免两次回补同时打上游，叠加触发限流 */
    private final AtomicBoolean running = new AtomicBoolean(false);

    public CollectService(MarketDataSource dataSource, MarketDataWriter writer, StockService stockService,
                          StockDailyMapper dailyMapper, CollectTaskLogMapper taskLogMapper,
                          ThreadPoolExecutor collectExecutor, StockProperties props, Clock clock) {
        this.dataSource = dataSource;
        this.writer = writer;
        this.stockService = stockService;
        this.dailyMapper = dailyMapper;
        this.taskLogMapper = taskLogMapper;
        this.collectExecutor = collectExecutor;
        this.props = props;
        this.clock = clock;
    }

    public record BatchSubmitted(String batchId, String taskType, int submitted, int skipped, LocalDate rangeEnd) {
    }

    /** 历史回补：从 start 拉到最近一个已收盘交易日。symbols 为空表示整个股票池 */
    public BatchSubmitted submitBackfill(LocalDate start, Collection<String> symbols) {
        LocalDate from = start != null ? start : props.collect().defaultStart();
        List<Stock> stocks = (symbols == null || symbols.isEmpty())
                ? stockService.listActive()
                : symbols.stream().map(stockService::getBySymbol).toList();
        return submit(BACKFILL, stocks, s -> from);
    }

    /** 每日更新：每只股票从库里最后一个交易日的下一天开始拉；库里没有数据则从默认起点拉 */
    public BatchSubmitted submitDaily() {
        return submit(DAILY, stockService.listActive(), s -> {
            LocalDate latest = dailyMapper.selectLatestTradeDate(s.getId());
            return latest != null ? latest.plusDays(1) : props.collect().defaultStart();
        });
    }

    public List<CollectTaskLog> listBatch(String batchId) {
        List<CollectTaskLog> logs = taskLogMapper.selectList(Wrappers.<CollectTaskLog>lambdaQuery()
                .eq(CollectTaskLog::getBatchId, batchId)
                .orderByAsc(CollectTaskLog::getId));
        if (logs.isEmpty()) {
            throw new BizException(ErrorCode.BATCH_NOT_FOUND, "批次不存在: " + batchId);
        }
        return logs;
    }

    private BatchSubmitted submit(String taskType, List<Stock> stocks, Function<Stock, LocalDate> startOf) {
        if (!running.compareAndSet(false, true)) {
            throw new BizException(ErrorCode.COLLECT_RUNNING, "已有采集批次在执行，请稍后再试");
        }
        try {
            String batchId = UUID.randomUUID().toString();
            LocalDate end = MarketClock.lastClosedSession(clock);
            List<CompletableFuture<Void>> futures = new ArrayList<>();
            int skipped = 0;
            for (Stock stock : stocks) {
                LocalDate start = startOf.apply(stock);
                CollectTaskLog task = newTask(batchId, taskType, stock, start, end);
                if (start.isAfter(end)) {
                    task.setStatus("SKIPPED");   // 已经是最新
                    task.setRangeStart(end);
                    taskLogMapper.insert(task);
                    skipped++;
                    continue;
                }
                taskLogMapper.insert(task);
                futures.add(CompletableFuture.runAsync(() -> runTask(task), collectExecutor));
            }
            long t0 = System.nanoTime();
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).whenComplete((v, ex) -> {
                running.set(false);
                log.info("batch {} {} finished: {} tasks in {} ms", batchId, taskType, futures.size(),
                        Duration.ofNanos(System.nanoTime() - t0).toMillis());
            });
            log.info("batch {} {} submitted: {} tasks, {} skipped, end={}", batchId, taskType,
                    futures.size(), skipped, end);
            return new BatchSubmitted(batchId, taskType, futures.size(), skipped, end);
        } catch (RuntimeException e) {
            running.set(false);
            throw e;
        }
    }

    private CollectTaskLog newTask(String batchId, String taskType, Stock stock, LocalDate start, LocalDate end) {
        CollectTaskLog t = new CollectTaskLog();
        t.setBatchId(batchId);
        t.setStockId(stock.getId());
        t.setSymbol(stock.getSymbol());
        t.setTaskType(taskType);
        t.setRangeStart(start);
        t.setRangeEnd(end);
        t.setStatus("PENDING");
        t.setBarCount(0);
        t.setActionCount(0);
        t.setAttempts(0);
        return t;
    }

    /** 在采集线程中执行：取数（带重试）→ 写库 → 更新任务状态。任何异常都落到任务记录里，不往外抛 */
    void runTask(CollectTaskLog task) {
        CollectTaskLog upd = new CollectTaskLog();
        upd.setId(task.getId());
        upd.setStatus("RUNNING");
        upd.setStartedAt(now());
        taskLogMapper.updateById(upd);

        int attempt = 0;
        try {
            HistoryData data = null;
            int maxAttempts = Math.max(1, props.collector().maxAttempts());
            while (data == null) {
                attempt++;
                try {
                    data = dataSource.fetchHistory(task.getSymbol(), task.getRangeStart(), task.getRangeEnd());
                } catch (UpstreamException e) {
                    if (!e.isRetryable() || attempt >= maxAttempts) {
                        throw e;
                    }
                    Duration backoff = backoff(attempt, e.isRateLimited());
                    log.warn("{} attempt {} failed, retry in {}s: {}", task.getSymbol(), attempt,
                            backoff.toSeconds(), e.getMessage());
                    Thread.sleep(backoff.toMillis());
                }
            }
            String note = coverageNote(task, data);
            int bars = writer.saveBars(task.getStockId(), data);
            int actions = writer.saveActions(task.getStockId(), data);

            upd = new CollectTaskLog();
            upd.setId(task.getId());
            upd.setStatus("SUCCESS");
            upd.setSource(data.source());
            upd.setBarCount(bars);
            upd.setActionCount(actions);
            upd.setAttempts(attempt);
            upd.setErrorMsg(note);
            upd.setFinishedAt(now());
            taskLogMapper.updateById(upd);
            log.info("{} {} {}..{} ok: {} bars, {} actions from {}", task.getTaskType(), task.getSymbol(),
                    task.getRangeStart(), task.getRangeEnd(), bars, actions, data.source());
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.error("{} {} failed after {} attempts", task.getTaskType(), task.getSymbol(), attempt, e);
            upd = new CollectTaskLog();
            upd.setId(task.getId());
            upd.setStatus("FAILED");
            upd.setAttempts(attempt);
            upd.setErrorMsg(truncate(e.getClass().getSimpleName() + ": " + e.getMessage(), 1000));
            upd.setFinishedAt(now());
            taskLogMapper.updateById(upd);
        }
    }

    /**
     * 返回的数据没有覆盖到区间最后一天时给出说明。可能是节假日，也可能是上游还没发布当天数据，
     * 后者下次增量更新会自动补上（增量从库里最后一天的下一天开始）。
     */
    private String coverageNote(CollectTaskLog task, HistoryData data) {
        LocalDate last = data.bars().stream().map(HistoryData.Bar::date).max(LocalDate::compareTo).orElse(null);
        if (last != null && !last.isBefore(task.getRangeEnd())) {
            return null;
        }
        String note = "数据只到 " + (last == null ? "（无数据）" : last) + "，区间截止 " + task.getRangeEnd()
                + "：可能是节假日或上游尚未发布";
        log.warn("{} {}", task.getSymbol(), note);
        return note;
    }

    /** 普通错误指数退避 2s、4s、8s…；被限流时按更长的固定间隔线性增加，否则会延长封禁 */
    private Duration backoff(int attempt, boolean rateLimited) {
        StockProperties.Collector c = props.collector();
        return rateLimited
                ? c.rateLimitedBackoff().multipliedBy(attempt)
                : c.backoffBase().multipliedBy(1L << (attempt - 1));
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
