package com.example.stock.backtest.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.example.stock.backtest.engine.BacktestEngine;
import com.example.stock.backtest.engine.BacktestParams;
import com.example.stock.backtest.engine.Bar;
import com.example.stock.backtest.engine.CorpAction;
import com.example.stock.backtest.engine.EquityCurve;
import com.example.stock.backtest.engine.Metrics;
import com.example.stock.backtest.engine.NoDataException;
import com.example.stock.backtest.engine.Portfolio;
import com.example.stock.backtest.engine.Strategy;
import com.example.stock.backtest.engine.SymbolResult;
import com.example.stock.backtest.engine.Trade;
import com.example.stock.backtest.entity.BacktestReport;
import com.example.stock.backtest.entity.BacktestTask;
import com.example.stock.backtest.strategy.BuyAndHoldStrategy;
import com.example.stock.backtest.strategy.StrategyRegistry;
import com.example.stock.common.BizException;
import com.example.stock.config.StockProperties;
import com.example.stock.market.entity.CorporateAction;
import com.example.stock.market.entity.Stock;
import com.example.stock.market.entity.StockDaily;
import com.example.stock.market.mapper.CorporateActionMapper;
import com.example.stock.market.mapper.StockDailyMapper;
import com.example.stock.market.service.StockService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 执行一个回测任务：多只股票并行回测（每只同时跑策略和买入持有基准），再合并成组合报告。
 */
@Slf4j
@Service
public class BacktestRunner {

    private final StrategyRegistry registry;
    private final StockService stockService;
    private final StockDailyMapper dailyMapper;
    private final CorporateActionMapper actionMapper;
    private final ThreadPoolExecutor backtestExecutor;
    private final ObjectMapper objectMapper;
    private final StockProperties.Backtest cfg;

    public BacktestRunner(StrategyRegistry registry, StockService stockService, StockDailyMapper dailyMapper,
                          CorporateActionMapper actionMapper, ThreadPoolExecutor backtestExecutor,
                          ObjectMapper objectMapper, StockProperties props) {
        this.registry = registry;
        this.stockService = stockService;
        this.dailyMapper = dailyMapper;
        this.actionMapper = actionMapper;
        this.backtestExecutor = backtestExecutor;
        this.objectMapper = objectMapper;
        this.cfg = props.backtest();
    }

    /** 重试也不会成功的错误：参数不对、没有数据、股票不存在。任务直接失败，不让消息重试 */
    public static boolean isPermanent(Throwable e) {
        return e instanceof NoDataException || e instanceof IllegalArgumentException
                || (e instanceof BizException be && be.getErrorCode().getHttpStatus().is4xxClientError());
    }

    public BacktestReport run(BacktestTask task) {
        long t0 = System.nanoTime();
        Strategy strategy = registry.find(task.getStrategy())
                .orElseThrow(() -> new IllegalArgumentException("策略不存在：" + task.getStrategy()));
        Strategy benchmark = registry.find(BuyAndHoldStrategy.NAME).orElseThrow();
        Map<String, Double> params = readParams(task.getParams());
        int warmup = strategy.create(params).warmupBars();
        List<String> symbols = Arrays.asList(task.getSymbols().split(","));
        double cashEach = task.getInitialCash().doubleValue() / symbols.size();
        BacktestParams p = new BacktestParams(cashEach, task.getFeeRate().doubleValue(),
                task.getSlippageRate().doubleValue(), task.getStartDate(), task.getEndDate());
        // 预热数据：一年约 252 个交易日对 365 个自然日，按 1.5 倍往前多取，再留 15 天余量
        LocalDate loadFrom = task.getStartDate().minusDays(warmup * 3L / 2 + 15);

        List<CompletableFuture<SymbolRun>> futures = new ArrayList<>(symbols.size());
        for (String symbol : symbols) {
            futures.add(CompletableFuture.supplyAsync(() -> {
                Stock stock = stockService.getBySymbol(symbol);
                List<Bar> bars = loadBars(stock.getId(), loadFrom, task.getEndDate());
                List<CorpAction> actions = loadActions(stock.getId(), loadFrom, task.getEndDate());
                SymbolResult s = BacktestEngine.run(symbol, bars, actions, strategy.create(params), p);
                SymbolResult b = BacktestEngine.run(symbol, bars, actions, benchmark.create(Map.of()), p);
                return new SymbolRun(s, b);
            }, backtestExecutor));
        }
        List<SymbolRun> runs;
        try {
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
            runs = futures.stream().map(CompletableFuture::join).toList();
        } catch (CompletionException e) {
            // 把线程池里抛出的原始异常拿出来，交给上层判断是否可以重试
            throw e.getCause() instanceof RuntimeException re ? re : e;
        }
        BacktestReport report = assemble(task, runs);
        report.setElapsedMs((int) ((System.nanoTime() - t0) / 1_000_000));
        return report;
    }

    private BacktestReport assemble(BacktestTask task, List<SymbolRun> runs) {
        EquityCurve portfolio = Portfolio.merge(runs.stream().map(SymbolRun::strategy).toList());
        EquityCurve bench = Portfolio.merge(runs.stream().map(SymbolRun::benchmark).toList());
        Metrics m = Metrics.of(portfolio);
        Metrics bm = Metrics.of(bench);

        List<Trade> allTrades = runs.stream().flatMap(r -> r.strategy().trades().stream())
                .sorted(Comparator.comparing(Trade::entryDate).thenComparing(Trade::symbol)).toList();
        List<Trade> closed = allTrades.stream().filter(t -> !t.open()).toList();
        long wins = closed.stream().filter(t -> t.pnl() > 0).count();

        List<Map<String, Object>> perSymbol = new ArrayList<>();
        for (SymbolRun r : runs) {
            Metrics sm = Metrics.of(r.strategy().curve());
            List<Trade> st = r.strategy().trades().stream().filter(t -> !t.open()).toList();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("symbol", r.strategy().symbol());
            row.put("totalReturn", round(sm.totalReturn(), 6));
            row.put("maxDrawdown", round(sm.maxDrawdown(), 6));
            row.put("tradeCount", st.size());
            row.put("winRate", st.isEmpty() ? null : round((double) st.stream().filter(t -> t.pnl() > 0).count() / st.size(), 4));
            row.put("benchmarkReturn", round(Metrics.of(r.benchmark().curve()).totalReturn(), 6));
            row.put("firstDate", r.strategy().curve().dates().get(0));
            perSymbol.add(row);
        }

        List<Object[]> curve = new ArrayList<>(portfolio.dates().size());
        for (int i = 0; i < portfolio.dates().size(); i++) {
            curve.add(new Object[]{portfolio.dates().get(i), round(portfolio.equity()[i], 2), round(bench.equity()[i], 2)});
        }
        List<Map<String, Object>> tradeRows = allTrades.stream().limit(cfg.maxTradesStored()).map(t -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("symbol", t.symbol());
            row.put("entryDate", t.entryDate());
            row.put("entryPrice", round(t.entryPrice(), 4));
            row.put("exitDate", t.exitDate());
            row.put("exitPrice", round(t.exitPrice(), 4));
            row.put("shares", t.shares());
            row.put("pnl", round(t.pnl(), 2));
            row.put("returnPct", round(t.returnPct(), 6));
            row.put("open", t.open());
            return row;
        }).toList();

        BacktestReport r = new BacktestReport();
        r.setTaskId(task.getId());
        r.setTotalReturn(round(m.totalReturn(), 6));
        r.setAnnualReturn(round(m.annualReturn(), 6));
        r.setMaxDrawdown(round(m.maxDrawdown(), 6));
        r.setMaxDdPeak(m.drawdownPeak());
        r.setMaxDdTrough(m.drawdownTrough());
        r.setSharpe(m.sharpe() == null ? null : round(m.sharpe(), 4));
        r.setVolatility(round(m.volatility(), 6));
        r.setTradeCount(closed.size());
        r.setWinRate(closed.isEmpty() ? null : round((double) wins / closed.size(), 4));
        r.setFinalEquity(round(portfolio.last(), 2));
        r.setBenchmarkReturn(round(bm.totalReturn(), 6));
        r.setBenchmarkMaxDd(round(bm.maxDrawdown(), 6));
        r.setPerSymbol(toJson(perSymbol));
        r.setEquityCurve(toJson(curve));
        r.setTrades(toJson(Map.of("total", allTrades.size(), "items", tradeRows)));
        return r;
    }

    private List<Bar> loadBars(long stockId, LocalDate from, LocalDate to) {
        List<StockDaily> rows = dailyMapper.selectList(new LambdaQueryWrapper<StockDaily>()
                .select(StockDaily::getTradeDate, StockDaily::getOpenPrice, StockDaily::getHighPrice,
                        StockDaily::getLowPrice, StockDaily::getClosePrice, StockDaily::getVolume)
                .eq(StockDaily::getStockId, stockId)
                .between(StockDaily::getTradeDate, from, to)
                .orderByAsc(StockDaily::getTradeDate));
        return rows.stream().map(d -> new Bar(d.getTradeDate(), d.getOpenPrice().doubleValue(),
                d.getHighPrice().doubleValue(), d.getLowPrice().doubleValue(), d.getClosePrice().doubleValue(),
                d.getVolume())).toList();
    }

    private List<CorpAction> loadActions(long stockId, LocalDate from, LocalDate to) {
        List<CorporateAction> rows = actionMapper.selectList(new LambdaQueryWrapper<CorporateAction>()
                .eq(CorporateAction::getStockId, stockId)
                .between(CorporateAction::getActionDate, from, to));
        return rows.stream().map(a -> new CorpAction(a.getActionDate(),
                CorpAction.Type.valueOf(a.getActionType()), a.getValue().doubleValue())).toList();
    }

    private Map<String, Double> readParams(String json) {
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("策略参数不是合法 JSON", e);
        }
    }

    private String toJson(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static double round(double v, int scale) {
        double f = Math.pow(10, scale);
        return Math.round(v * f) / f;
    }

    private record SymbolRun(SymbolResult strategy, SymbolResult benchmark) {
    }
}
