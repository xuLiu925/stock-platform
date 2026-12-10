package com.example.stock.backtest.client;

import com.example.stock.common.ApiResponse;
import com.example.stock.common.BizException;
import com.example.stock.common.ErrorCode;
import com.alibaba.csp.sentinel.Entry;
import com.alibaba.csp.sentinel.SphU;
import com.alibaba.csp.sentinel.Tracer;
import com.alibaba.csp.sentinel.slots.block.BlockException;
import feign.FeignException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 包一层 Feign 调用，把行情服务的错误翻译成本项目的异常，决定回测任务要不要重试：
 * <ul>
 *   <li>行情服务回 404（股票不存在）→ BizException(STOCK_NOT_FOUND)，4xx，回测执行时视为永久失败，不重试；</li>
 *   <li>其他 4xx（参数不对，说明是调用方的 bug）→ IllegalArgumentException，同样不重试：重试多少次结果都一样；</li>
 *   <li>连不上、超时、5xx、没有可用实例 → 原样抛出，执行时视为临时失败，交给 RocketMQ 稍后重投；</li>
 *   <li>提交回测时校验股票，行情服务不可用 → 503 告诉用户稍后再试，而不是 500。</li>
 * </ul>
 * 取日线外面套了 Sentinel 熔断（资源名 {@value #SERIES_RESOURCE}，规则在 Nacos 的 backtest-degrade-rules）：
 * 行情服务变慢或者大量报错时熔断打开，后面的调用直接失败、不再等超时，任务交给 RocketMQ 稍后重投；
 * 熔断时长过后放一个请求试探，成功就恢复。4xx 是调用方的问题，不计入异常比例。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MarketData {

    public static final String SERIES_RESOURCE = "market-series";

    private final MarketClient client;

    /** 提交时校验：返回规范化（大写）后的代码，保持请求里的顺序、去重；不存在的抛 404 */
    public List<String> requireSymbols(Collection<String> symbols) {
        ApiResponse<List<MarketClient.StockBrief>> resp;
        try {
            resp = client.listActive();
        } catch (RuntimeException e) {
            log.warn("query stock list from market service failed: {}", e.toString());
            throw new BizException(ErrorCode.SERVICE_UNAVAILABLE, "行情服务暂时不可用，请稍后再试");
        }
        Set<String> known = new LinkedHashSet<>();
        if (resp != null && resp.data() != null) {
            resp.data().forEach(s -> known.add(s.symbol()));
        }
        Set<String> out = new LinkedHashSet<>();
        for (String s : symbols) {
            String u = s == null ? "" : s.trim().toUpperCase();
            if (!known.contains(u)) {
                throw new BizException(ErrorCode.STOCK_NOT_FOUND, "股票不存在: " + s);
            }
            out.add(u);
        }
        return List.copyOf(out);
    }

    public MarketClient.Series series(String symbol, LocalDate from, LocalDate to) {
        Entry entry;
        try {
            entry = SphU.entry(SERIES_RESOURCE);
        } catch (BlockException e) {
            // 熔断打开：不发请求。抛普通运行时异常 → 回测执行时视为临时失败，RocketMQ 稍后重投
            throw new MarketUnavailableException("行情服务熔断中（" + e.getClass().getSimpleName() + "），稍后重试");
        }
        try {
            return doSeries(symbol, from, to);
        } catch (RuntimeException e) {
            if (!(e instanceof BizException) && !(e instanceof IllegalArgumentException)) {
                Tracer.traceEntry(e, entry);   // 只把连不上、超时、5xx 计入异常比例
            }
            throw e;
        } finally {
            entry.exit();
        }
    }

    /** 熔断打开时抛出：临时失败，会重试 */
    public static class MarketUnavailableException extends RuntimeException {
        public MarketUnavailableException(String message) {
            super(message);
        }
    }

    private MarketClient.Series doSeries(String symbol, LocalDate from, LocalDate to) {
        ApiResponse<MarketClient.Series> resp;
        try {
            resp = client.series(symbol, from, to);
        } catch (FeignException.NotFound e) {
            throw new BizException(ErrorCode.STOCK_NOT_FOUND, "股票不存在: " + symbol);
        } catch (FeignException e) {
            if (e.status() >= 400 && e.status() < 500) {
                throw new IllegalArgumentException("行情服务拒绝请求 (" + e.status() + "): " + e.contentUTF8(), e);
            }
            throw e;
        }
        if (resp == null || resp.code() != 0 || resp.data() == null) {
            // 行情服务正常返回却没有数据，属于对方的异常，按临时失败处理（重试）
            throw new IllegalStateException("market series " + symbol + " bad response: " + (resp == null ? null : resp.message()));
        }
        return resp.data();
    }
}
