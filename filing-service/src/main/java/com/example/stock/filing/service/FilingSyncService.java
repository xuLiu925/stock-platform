package com.example.stock.filing.service;

import com.example.stock.common.ApiResponse;
import com.example.stock.common.BizException;
import com.example.stock.common.ErrorCode;
import com.example.stock.filing.config.FilingProperties;
import com.example.stock.common.UpstreamException;
import com.example.stock.filing.client.MarketClient;
import com.example.stock.filing.client.SecCollectorClient;
import com.example.stock.filing.client.SecDtos;
import com.example.stock.filing.entity.SecFiling;
import com.example.stock.filing.entity.SecFilingContent;
import com.example.stock.filing.mapper.SecFilingContentMapper;
import com.example.stock.filing.mapper.SecFilingMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.redisson.api.RBucket;
import org.redisson.api.RedissonClient;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 公告同步：从 SEC 列出公告 → 跳过已有的 → 下载正文 → 元数据和正文在一个事务里入库（状态 FETCHED）→ 发索引消息。
 * <p>
 * MySQL 和 ES 的一致性用“状态字段 + 补偿扫描”保证（本地消息表的简化版）：
 * 入库成功但消息没发出去（Broker 挂了、进程崩了），公告停在 FETCHED；补偿任务定期把 FETCHED 太久的重新发消息。
 * 消费端是幂等的，重复发不会出问题。所以这里不需要第三阶段那样的事务消息。
 */
@Slf4j
@Service
public class FilingSyncService {

    private static final String LOCK_KEY = "lock:filing-sync";

    private final SecCollectorClient client;
    private final MarketClient marketClient;
    private final SecFilingMapper filingMapper;
    private final SecFilingContentMapper contentMapper;
    private final TransactionTemplate tx;
    private final RocketMQTemplate rocketMQTemplate;
    private final RedissonClient redisson;
    private final ObjectMapper objectMapper;
    private final ThreadPoolExecutor executor;
    private final FilingProperties props;
    private final Clock clock;

    public FilingSyncService(SecCollectorClient client, MarketClient marketClient, SecFilingMapper filingMapper,
                             SecFilingContentMapper contentMapper, TransactionTemplate tx,
                             RocketMQTemplate rocketMQTemplate, RedissonClient redisson, ObjectMapper objectMapper,
                             @org.springframework.beans.factory.annotation.Qualifier("filingSyncExecutor")
                             ThreadPoolExecutor executor, FilingProperties props, Clock clock) {
        this.client = client;
        this.marketClient = marketClient;
        this.filingMapper = filingMapper;
        this.contentMapper = contentMapper;
        this.tx = tx;
        this.rocketMQTemplate = rocketMQTemplate;
        this.redisson = redisson;
        this.objectMapper = objectMapper;
        this.executor = executor;
        this.props = props;
        this.clock = clock;
    }

    public record SymbolResult(String symbol, int listed, int added, int skipped, int failed, String error) {
    }

    public record SyncSummary(LocalDate since, List<SymbolResult> symbols, int added, int failed, long elapsedMs) {
    }

    public record Accepted(String runId, LocalDate since, List<String> symbols) {
    }

    /** 异步同步（管理接口用）。同一时间只允许一个同步在跑，跨实例也成立（Redis SET NX）。 */
    public Accepted submit(List<String> symbols, LocalDate since) {
        List<String> list = resolveSymbols(symbols);
        LocalDate from = since != null ? since : defaultSince();
        String runId = UUID.randomUUID().toString().substring(0, 8);
        RBucket<String> lock = acquire(runId);
        try {
            executor.execute(() -> {
                try {
                    sync(list, from);
                } catch (RuntimeException e) {
                    log.error("filing sync {} failed", runId, e);
                } finally {
                    release(lock, runId);
                }
            });
        } catch (RuntimeException e) {
            release(lock, runId);
            throw e;
        }
        return new Accepted(runId, from, list);
    }

    /** 同步执行（XXL-JOB 用，任务结果要反映真实成败） */
    public SyncSummary syncNow(List<String> symbols, LocalDate since) {
        String runId = UUID.randomUUID().toString().substring(0, 8);
        RBucket<String> lock = acquire(runId);
        try {
            return sync(resolveSymbols(symbols), since != null ? since : defaultSince());
        } finally {
            release(lock, runId);
        }
    }

    private SyncSummary sync(List<String> symbols, LocalDate since) {
        long t0 = System.currentTimeMillis();
        List<SymbolResult> results = new ArrayList<>();
        for (String symbol : symbols) {
            results.add(syncSymbol(symbol, since));
        }
        int added = results.stream().mapToInt(SymbolResult::added).sum();
        int failed = results.stream().mapToInt(SymbolResult::failed).sum();
        SyncSummary summary = new SyncSummary(since, results, added, failed, System.currentTimeMillis() - t0);
        log.info("filing sync since {} done: {} added, {} failed in {} ms", since, added, failed, summary.elapsedMs());
        return summary;
    }

    private SymbolResult syncSymbol(String symbol, LocalDate since) {
        SecDtos.FilingList list;
        try {
            list = client.listFilings(symbol, since, props.filing().forms());
        } catch (UpstreamException e) {
            log.warn("list filings {} failed: {}", symbol, e.getMessage());
            return new SymbolResult(symbol, 0, 0, 0, 0, e.getMessage());
        }
        Set<String> existing = new HashSet<>(filingMapper.selectAccessions(symbol));
        int added = 0, skipped = 0, failed = 0;
        for (SecDtos.FilingMeta meta : list.filings()) {
            if (existing.contains(meta.accessionNo())) {
                skipped++;
                continue;
            }
            try {
                SecDtos.FilingDocument doc = client.document(symbol, meta);
                Long id = save(list, meta, doc);
                if (id == null) {
                    skipped++;   // 并发插入，别人已经入库
                    continue;
                }
                added++;
                sendIndexMessage(id, false, meta.accessionNo());
            } catch (UpstreamException e) {
                failed++;   // 只影响这一篇，下次同步还会再试（没入库）
                log.warn("fetch {} {} {} failed: {}", symbol, meta.form(), meta.accessionNo(), e.getMessage());
            }
        }
        log.info("filings {}: {} listed, {} added, {} skipped, {} failed", symbol, list.filings().size(), added,
                skipped, failed);
        return new SymbolResult(symbol, list.filings().size(), added, skipped, failed, null);
    }

    private Long save(SecDtos.FilingList list, SecDtos.FilingMeta meta, SecDtos.FilingDocument doc) {
        String json;
        try {
            json = objectMapper.writeValueAsString(doc.sections());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
        SecFiling f = new SecFiling();
        f.setSymbol(list.symbol());
        f.setCik(list.cik());
        f.setCompany(list.company());
        f.setAccessionNo(meta.accessionNo());
        f.setForm(meta.form());
        f.setFilingDate(meta.filingDate());
        f.setReportDate(meta.reportDate());
        f.setPrimaryDoc(meta.primaryDocument());
        f.setUrl(meta.url());
        f.setItems(meta.items());
        f.setSectionCount(doc.sections().size());
        f.setCharCount(doc.charCount());
        f.setStatus(SecFiling.FETCHED);
        try {
            return tx.execute(st -> {
                filingMapper.insert(f);
                contentMapper.insert(new SecFilingContent(f.getId(), json));
                return f.getId();
            });
        } catch (DuplicateKeyException e) {
            return null;
        }
    }

    /**
     * 发索引消息。在事务提交之后发：先发后提交的话，消费者可能读不到还没提交的数据。
     * 发送失败不抛异常：公告停在 FETCHED，由 {@link #resendStale()} 补发。
     */
    public boolean sendIndexMessage(long filingId, boolean force, String key) {
        try {
            rocketMQTemplate.syncSend(FilingMessages.TOPIC, MessageBuilder.withPayload(FilingMessages.body(filingId, force))
                    .setHeader(RocketMQHeaders.KEYS, key).build(), 3000);
            return true;
        } catch (RuntimeException e) {
            log.warn("send index message for filing {} failed, compensation will retry: {}", filingId, e.toString());
            return false;
        }
    }

    /** 补偿：FETCHED 超过 resendAfter 还没索引的公告，重新发消息。返回补发成功的条数 */
    public int resendStale() {
        LocalDateTime before = LocalDateTime.now(clock).minus(props.filing().resendAfter());
        List<Long> ids = filingMapper.selectStaleFetched(before, 500);
        int sent = 0;
        for (Long id : ids) {
            if (sendIndexMessage(id, false, "resend-" + id)) {
                sent++;
            }
        }
        if (!ids.isEmpty()) {
            log.info("resent index messages: {}/{}", sent, ids.size());
        }
        return sent;
    }

    /** 手动重建一篇公告的索引（如 FAILED 之后排除了问题） */
    public void reindex(long filingId) {
        if (filingMapper.markFetched(filingId) == 0) {
            throw new BizException(ErrorCode.FILING_NOT_FOUND, "公告不存在: " + filingId);
        }
        if (!sendIndexMessage(filingId, true, "reindex-" + filingId)) {
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "消息队列不可用，补偿任务稍后会重试");
        }
    }

    /**
     * 重建所有过时的索引（换了向量模型或切块规则）。逐篇改回 FETCHED 再发消息，发送失败的由补偿任务补发。
     * 返回需要重建的公告数
     */
    public int reindexOutdated(String symbol, String model) {
        List<Long> ids = filingMapper.selectOutdated(model, ChunkSplitter.VERSION,
                symbol == null ? null : symbol.toUpperCase());
        for (Long id : ids) {
            filingMapper.markFetched(id);
            sendIndexMessage(id, true, "outdated-" + id);
        }
        log.info("reindex outdated filings (symbol={}): {}", symbol, ids.size());
        return ids.size();
    }

    private List<String> resolveSymbols(List<String> symbols) {
        List<String> pool = stockPool();
        if (symbols == null || symbols.isEmpty()) {
            return pool;
        }
        List<String> upper = symbols.stream().map(String::trim).map(String::toUpperCase).distinct().toList();
        for (String s : upper) {
            if (!pool.contains(s)) {
                throw new BizException(ErrorCode.STOCK_NOT_FOUND, "不在股票池中: " + s);
            }
        }
        return upper;
    }

    /**
     * 股票池从行情服务查。行情服务不可用时同步直接失败（返回 503），不退回本地写死的列表：
     * 同步是每天一次的批处理，失败了调度中心会报警、第二天自动重跑，而一份过期的股票池会悄悄漏抓或多抓。
     */
    private List<String> stockPool() {
        ApiResponse<List<MarketClient.StockBrief>> resp;
        try {
            resp = marketClient.listActive();
        } catch (RuntimeException e) {
            log.warn("query stock pool from market service failed: {}", e.toString());
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "行情服务不可用，查不到股票池: " + e.getClass().getSimpleName());
        }
        if (resp == null || resp.code() != 0 || resp.data() == null || resp.data().isEmpty()) {
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "行情服务返回的股票池为空: " + (resp == null ? null : resp.message()));
        }
        return resp.data().stream().map(MarketClient.StockBrief::symbol).toList();
    }

    private LocalDate defaultSince() {
        return LocalDate.now(clock).minusDays(props.filing().lookbackDays());
    }

    private RBucket<String> acquire(String runId) {
        RBucket<String> lock = redisson.getBucket(LOCK_KEY, org.redisson.client.codec.StringCodec.INSTANCE);
        try {
            // 2 小时兜底过期：进程崩溃时锁不会永久残留；全量同步 20 只股票实测在这个时间内
            if (!lock.setIfAbsent(runId, Duration.ofHours(2))) {
                throw new BizException(ErrorCode.FILING_SYNC_RUNNING, "已有公告同步在执行: " + lock.get());
            }
        } catch (org.redisson.client.RedisException e) {
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "Redis 不可用，无法加锁");
        }
        return lock;
    }

    /** 只删自己的锁：比较并删除（Redisson 的 compareAndSet 到 null 是原子的） */
    private void release(RBucket<String> lock, String runId) {
        try {
            lock.compareAndSet(runId, null);
        } catch (RuntimeException e) {
            log.warn("release filing sync lock failed, it will expire: {}", e.toString());
        }
    }
}
