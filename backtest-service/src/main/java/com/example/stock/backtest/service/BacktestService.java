package com.example.stock.backtest.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.example.stock.backtest.engine.Strategy;
import com.example.stock.backtest.entity.BacktestReport;
import com.example.stock.backtest.entity.BacktestTask;
import com.example.stock.backtest.mapper.BacktestReportMapper;
import com.example.stock.backtest.mapper.BacktestTaskMapper;
import com.example.stock.backtest.strategy.StrategyRegistry;
import com.example.stock.backtest.web.BacktestRequest;
import com.example.stock.backtest.web.BacktestTaskVO;
import com.example.stock.common.BizException;
import com.example.stock.common.ErrorCode;
import com.example.stock.backtest.config.BacktestProperties;
import com.example.stock.backtest.config.BacktestRuntimeProperties;
import com.example.stock.common.config.RefreshableProperties;
import com.example.stock.backtest.client.MarketData;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.LocalTransactionState;
import org.apache.rocketmq.client.producer.TransactionSendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** 提交和查询回测任务。 */
@Slf4j
@Service
public class BacktestService {

    private static final Pattern REQUEST_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final BigDecimal DEFAULT_CASH = new BigDecimal("100000");
    private static final BigDecimal DEFAULT_RATE = new BigDecimal("0.0005");

    private final BacktestTaskMapper taskMapper;
    private final BacktestReportMapper reportMapper;
    private final StrategyRegistry registry;
    private final MarketData marketData;
    private final RocketMQTemplate rocketMQTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final BacktestProperties.Backtest cfg;
    private final RefreshableProperties<BacktestRuntimeProperties> runtime;

    public BacktestService(BacktestTaskMapper taskMapper, BacktestReportMapper reportMapper, StrategyRegistry registry,
                           MarketData marketData, RocketMQTemplate rocketMQTemplate, ObjectMapper objectMapper,
                           Clock clock, BacktestProperties props,
                           RefreshableProperties<BacktestRuntimeProperties> runtime) {
        this.taskMapper = taskMapper;
        this.reportMapper = reportMapper;
        this.registry = registry;
        this.marketData = marketData;
        this.rocketMQTemplate = rocketMQTemplate;
        this.objectMapper = objectMapper;
        this.clock = clock;
        this.cfg = props.backtest();
        this.runtime = runtime;
    }

    public record Submitted(BacktestTaskVO task, boolean created) {
    }

    /**
     * 提交回测：校验参数 → 发事务消息（本地事务里插入任务）→ 立即返回任务 ID，不等回测完成。
     *
     * @param requestId 幂等键（请求头 Idempotency-Key），为空则生成一个；同一个用户重复提交同一个键返回同一个任务
     */
    public Submitted submit(long userId, String requestId, BacktestRequest req) {
        if (requestId == null || requestId.isBlank()) {
            requestId = UUID.randomUUID().toString().replace("-", "");
        } else if (!REQUEST_ID.matcher(requestId).matches()) {
            throw new IllegalArgumentException("Idempotency-Key 只能包含字母、数字、- 和 _，最长 64 个字符");
        }
        BacktestTask existing = taskMapper.selectByRequest(userId, requestId);
        if (existing != null) {
            return new Submitted(toVO(existing, null, false), false);
        }

        BacktestTask task = buildTask(userId, requestId, req);
        TransactionSendResult result;
        try {
            result = rocketMQTemplate.sendMessageInTransaction(
                    BacktestMessages.TOPIC + ":" + BacktestMessages.TAG_SUBMIT,
                    MessageBuilder.withPayload(BacktestMessages.body(task.getId()))
                            .setHeader(RocketMQHeaders.KEYS, String.valueOf(task.getId()))
                            .build(),
                    task);
        } catch (MessagingException e) {
            // 半消息都没发出去：本地事务不会执行，数据库里也不会留下没有消息的任务
            log.error("send backtest message failed for task {}", task.getId(), e);
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "消息队列暂时不可用，请稍后重试");
        }
        if (result.getLocalTransactionState() == LocalTransactionState.COMMIT_MESSAGE) {
            return new Submitted(toVO(task, null, false), true);
        }
        // 本地事务回滚：通常是同一个幂等键的并发请求抢先插入了
        existing = taskMapper.selectByRequest(userId, requestId);
        if (existing != null) {
            return new Submitted(toVO(existing, null, false), false);
        }
        throw new BizException(ErrorCode.INTERNAL_ERROR, "创建回测任务失败");
    }

    public BacktestTaskVO get(long userId, long taskId, boolean withCurve) {
        BacktestTask task = taskMapper.selectById(taskId);
        if (task == null || task.getUserId() != userId) {
            // 别人的任务也返回“不存在”，不暴露任务 ID 是否有效
            throw new BizException(ErrorCode.BACKTEST_NOT_FOUND, "回测任务不存在: " + taskId);
        }
        BacktestReport report = BacktestTask.SUCCESS.equals(task.getStatus()) ? reportMapper.selectById(taskId) : null;
        return toVO(task, report, withCurve);
    }

    public List<BacktestTaskVO> recent(long userId, int limit) {
        return taskMapper.selectRecent(userId, Math.min(Math.max(limit, 1), 100)).stream()
                .map(t -> toVO(t, null, false)).toList();
    }

    public List<Map<String, Object>> strategies() {
        return registry.all().stream()
                .map(s -> Map.<String, Object>of("name", s.name(), "description", s.description(),
                        "defaultParams", s.defaultParams()))
                .toList();
    }

    private BacktestTask buildTask(long userId, String requestId, BacktestRequest req) {
        Strategy strategy = registry.find(req.strategy())
                .orElseThrow(() -> new IllegalArgumentException("策略不存在：" + req.strategy()
                        + "，可用策略：" + registry.all().stream().map(Strategy::name).toList()));
        Map<String, Double> params = StrategyRegistry.mergeParams(strategy, req.params());
        strategy.create(params); // 校验参数，不合法抛 IllegalArgumentException → 400

        // 向行情服务校验股票：不存在抛 404，行情服务不可用抛 503
        Set<String> symbols = new LinkedHashSet<>(marketData.requireSymbols(req.symbols()));
        int maxSymbols = runtime.get().maxSymbols();   // 读一次：判断和提示用同一个值（Nacos 可能正好在中间改了）
        if (symbols.size() > maxSymbols) {
            throw new IllegalArgumentException("一次最多回测 " + maxSymbols + " 只股票");
        }
        LocalDate today = LocalDate.now(clock.withZone(NEW_YORK));
        if (req.start().isBefore(cfg.earliestStart())) {
            throw new IllegalArgumentException("start 不能早于 " + cfg.earliestStart());
        }
        if (req.end().isAfter(today)) {
            throw new IllegalArgumentException("end 不能晚于今天（美东时间 " + today + "）");
        }
        if (!req.end().isAfter(req.start().plusDays(29))) {
            throw new IllegalArgumentException("回测区间至少 30 天");
        }

        BacktestTask t = new BacktestTask();
        t.setId(IdWorker.getId());
        t.setUserId(userId);
        t.setRequestId(requestId);
        t.setStrategy(strategy.name());
        t.setParams(toJson(params));
        t.setSymbols(String.join(",", symbols));
        t.setStartDate(req.start());
        t.setEndDate(req.end());
        t.setInitialCash(req.initialCash() != null ? req.initialCash() : DEFAULT_CASH);
        t.setFeeRate(req.feeRate() != null ? req.feeRate() : DEFAULT_RATE);
        t.setSlippageRate(req.slippageRate() != null ? req.slippageRate() : DEFAULT_RATE);
        t.setStatus(BacktestTask.PENDING);
        t.setAttempts(0);
        return t;
    }

    private BacktestTaskVO toVO(BacktestTask t, BacktestReport r, boolean withCurve) {
        BacktestTaskVO.Report report = null;
        if (r != null) {
            report = new BacktestTaskVO.Report(r.getTotalReturn(), r.getAnnualReturn(), r.getMaxDrawdown(),
                    r.getMaxDdPeak(), r.getMaxDdTrough(), r.getSharpe(), r.getVolatility(), r.getTradeCount(),
                    r.getWinRate(), r.getFinalEquity(), r.getBenchmarkReturn(), r.getBenchmarkMaxDd(),
                    r.getElapsedMs(), readTree(r.getPerSymbol()), readTree(r.getTrades()),
                    withCurve ? readTree(r.getEquityCurve()) : null, BacktestTaskVO.DISCLAIMER);
        }
        return new BacktestTaskVO(String.valueOf(t.getId()), t.getStatus(), t.getStrategy(), readTree(t.getParams()),
                Arrays.asList(t.getSymbols().split(",")), t.getStartDate(), t.getEndDate(), t.getInitialCash(),
                t.getFeeRate(), t.getSlippageRate(), t.getAttempts(), t.getErrorMsg(), t.getCreatedAt(),
                t.getStartedAt(), t.getFinishedAt(), report);
    }

    private JsonNode readTree(String json) {
        try {
            return json == null ? null : objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private String toJson(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
