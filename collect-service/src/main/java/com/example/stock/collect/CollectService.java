package com.example.stock.collect;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.example.stock.collect.client.MarketClient;
import com.example.stock.collect.config.CollectProperties;
import com.example.stock.common.BizException;
import com.example.stock.common.ErrorCode;
import com.example.stock.common.MarketClock;
import com.example.stock.datasource.HistoryData;
import com.example.stock.datasource.MarketDataSource;
import com.example.stock.common.UpstreamException;
import com.example.stock.collect.entity.CollectTaskLog;
import com.example.stock.collect.mapper.CollectTaskLogMapper;
import com.example.stock.common.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;

/**
 * 采集调度：一只股票一个任务，提交到采集线程池异步执行，接口立即返回批次号。
 * 每个任务的状态写入 collect_task_log，可以按批次号查询进度。
 * <p>
 * 拆服务后，采集服务只负责“取数”：取到的数据通过 RocketMQ 发给行情服务，由行情服务写日线、清缓存、重建排行。
 * 采集服务不再访问 stock、stock_daily 等行情的表；要采哪些股票、每只从哪天开始，调行情服务的内部接口。
 */
@Slf4j
@Service
public class CollectService {

    public static final String BACKFILL = "BACKFILL";
    public static final String DAILY = "DAILY";
    /** 和单体时期同一个 key：拆分过渡期两边不会同时跑批次 */
    static final String COLLECT_LOCK = "sp:lock:collect";

    private final MarketDataSource dataSource;
    private final MarketDataPublisher publisher;
    private final MarketClient marketClient;
    private final CollectTaskLogMapper taskLogMapper;
    private final ThreadPoolExecutor collectExecutor;
    private final RedissonClient redisson;
    private final CollectProperties props;
    private final Clock clock;

    public CollectService(MarketDataSource dataSource, MarketDataPublisher publisher, MarketClient marketClient,
                          CollectTaskLogMapper taskLogMapper, ThreadPoolExecutor collectExecutor,
                          RedissonClient redisson, CollectProperties props, Clock clock) {
        this.dataSource = dataSource;
        this.publisher = publisher;
        this.marketClient = marketClient;
        this.taskLogMapper = taskLogMapper;
        this.collectExecutor = collectExecutor;
        this.redisson = redisson;
        this.props = props;
        this.clock = clock;
    }

    public record BatchSubmitted(String batchId, String taskType, int submitted, int skipped, LocalDate rangeEnd) {
    }

    /** 提交结果 + 整个批次完成的 Future（XXL-JOB 任务要等批次跑完才能汇报成功或失败） */
    public record BatchHandle(BatchSubmitted info, CompletableFuture<Void> done) {
    }

    /** 历史回补：从 start 拉到最近一个已收盘交易日。symbols 为空表示整个股票池 */
    public BatchHandle submitBackfill(LocalDate start, Collection<String> symbols) {
        LocalDate from = start != null ? start : props.collect().defaultStart();
        List<MarketClient.Target> all = targets();
        List<MarketClient.Target> stocks;
        if (symbols == null || symbols.isEmpty()) {
            stocks = all;
        } else {
            Map<String, MarketClient.Target> bySymbol = new LinkedHashMap<>();
            all.forEach(t -> bySymbol.put(t.symbol(), t));
            stocks = new ArrayList<>();
            for (String s : symbols) {
                MarketClient.Target t = bySymbol.get(s.trim().toUpperCase(Locale.ROOT));
                if (t == null) {
                    throw new BizException(ErrorCode.STOCK_NOT_FOUND, "股票不存在: " + s);
                }
                stocks.add(t);
            }
        }
        return submit(BACKFILL, stocks, s -> from);
    }

    /** 每日更新：每只股票从库里最后一个交易日的下一天开始拉；库里没有数据则从默认起点拉 */
    public BatchHandle submitDaily() {
        return submit(DAILY, targets(), s -> s.latestTradeDate() != null
                ? s.latestTradeDate().plusDays(1)
                : props.collect().defaultStart());
    }

    /**
     * 向行情服务查股票池和每只股票库里最后一个交易日。行情服务不可用时拒绝提交（503）：
     * 不知道从哪天开始采，宁可这次不采；每日任务失败会告警，下次调度再跑。
     */
    private List<MarketClient.Target> targets() {
        ApiResponse<List<MarketClient.Target>> resp;
        try {
            resp = marketClient.collectTargets();
        } catch (RuntimeException e) {
            log.warn("query collect targets from market service failed: {}", e.toString());
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "行情服务不可用，查不到股票池，请稍后再试");
        }
        if (resp == null || resp.code() != 0 || resp.data() == null) {
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "行情服务返回异常，查不到股票池");
        }
        return resp.data();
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

    /**
     * 同一时间只允许一个批次在跑（避免两次回补同时打上游、叠加触发限流）。用 Redis 分布式锁而不是 JVM 内的
     * AtomicBoolean：应用部署多个实例时也只有一个批次。
     * <p>
     * 两个细节：
     * <ul>
     *   <li>Redisson 的锁属于"线程"，但这里加锁在请求线程、解锁在批次完成的回调线程。
     *       所以用一个随机数当作持有者 ID，加锁和解锁都显式传它（tryLockAsync / unlockAsync 的 threadId 参数）；</li>
     *   <li>不指定租期，由看门狗每 10 秒续期；应用崩溃后 30 秒锁自动释放，不会死锁。</li>
     * </ul>
     * Redis 不可用时拒绝提交（返回 503）：宁可这次不采集，也不冒两个批次同时跑的风险。
     */
    private BatchHandle submit(String taskType, List<MarketClient.Target> stocks,
                               Function<MarketClient.Target, LocalDate> startOf) {
        RLock lock = redisson.getLock(COLLECT_LOCK);
        long owner = ThreadLocalRandom.current().nextLong(Long.MIN_VALUE, 0);  // 负数，不会和真实线程 ID 冲突
        acquire(lock, owner);
        try {
            String batchId = UUID.randomUUID().toString();
            LocalDate end = MarketClock.lastClosedSession(clock);
            List<CompletableFuture<Void>> futures = new ArrayList<>();
            int skipped = 0;
            for (MarketClient.Target stock : stocks) {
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
            CompletableFuture<Void> done = CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                    .whenComplete((v, ex) -> {
                        // 排行由行情服务在消费完这一批消息后自己重建（合并成一次），这里只释放锁
                        lock.unlockAsync(owner);
                        log.info("batch {} {} finished: {} tasks in {} ms", batchId, taskType, futures.size(),
                                Duration.ofNanos(System.nanoTime() - t0).toMillis());
                    });
            log.info("batch {} {} submitted: {} tasks, {} skipped, end={}", batchId, taskType,
                    futures.size(), skipped, end);
            return new BatchHandle(new BatchSubmitted(batchId, taskType, futures.size(), skipped, end), done);
        } catch (RuntimeException e) {
            lock.unlockAsync(owner);
            throw e;
        }
    }

    private static void acquire(RLock lock, long owner) {
        boolean locked;
        try {
            locked = lock.tryLockAsync(owner).toCompletableFuture().get(3, TimeUnit.SECONDS);
        } catch (ExecutionException | TimeoutException e) {
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "Redis 不可用，无法获取采集锁，请稍后再试");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "获取采集锁被中断");
        }
        if (!locked) {
            throw new BizException(ErrorCode.COLLECT_RUNNING, "已有采集批次在执行，请稍后再试");
        }
    }

    private CollectTaskLog newTask(String batchId, String taskType, MarketClient.Target stock, LocalDate start,
                                   LocalDate end) {
        CollectTaskLog t = new CollectTaskLog();
        t.setBatchId(batchId);
        t.setStockId(stock.stockId());
        t.setSymbol(stock.symbol());
        t.setTaskType(taskType);
        t.setRangeStart(start);
        t.setRangeEnd(end);
        t.setStatus("PENDING");
        t.setBarCount(0);
        t.setActionCount(0);
        t.setAttempts(0);
        return t;
    }

    /**
     * 在采集线程中执行：取数（带重试）→ 发消息给行情服务 → 更新任务状态。任何异常都落到任务记录里，不往外抛。
     * SUCCESS 的含义是“数据已取到、Broker 已确认收下”，行情服务写库是异步的（通常几百毫秒内），
     * bar_count 是取到的条数，行情服务写入时还会过滤掉明显错误的数据。
     */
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
            publisher.publish(task, data);
            int bars = data.bars().size();
            int actions = data.actions().size();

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
        CollectProperties.Collector c = props.collector();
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
