package com.example.stock.alert.sim;

import com.example.stock.alert.client.MarketClient;
import com.example.stock.alert.config.AlertRuntimeProperties;
import com.example.stock.common.config.RefreshableProperties;
import com.example.stock.alert.mq.PriceTick;
import com.example.stock.alert.mq.Topics;
import com.example.stock.common.ApiResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 模拟盘中行情：以最近一个交易日的收盘价为锚点，对数价格做均值回归的随机游走（离散的 OU 过程）：
 * ln p' = ln p + σ·N(0,1) − κ·ln(p / 锚点)。每隔 interval 给每只股票推一跳到 price-ticks，Key 是股票代码。
 * <p>
 * 为什么要均值回归：最初用的是纯几何随机游走，跑 6 小时（约 2 万跳）后 AAPL 从 352 漂到 258，
 * 用户按收盘价附近设的提醒永远触发不了。加了回拉项后，价格的长期标准差约为 σ/√(2κ)（σ=0.2%、κ=0.001 时约 4.5%），
 * 偏离的半衰期约 ln2/κ ≈ 700 跳（每秒一跳约 12 分钟）。
 * <p>
 * 这是<b>模拟</b>数据，只用来演示 Kafka 流式处理，不是真实行情（项目不接实时行情源）。
 * 起点取不到（行情服务不可用）时这一轮跳过，下一轮再试。
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "stock.alert.simulator", name = "enabled", havingValue = "true")
public class TickSimulator {

    private final MarketClient marketClient;
    private final KafkaTemplate<String, Object> kafka;
    private final RefreshableProperties<AlertRuntimeProperties> runtime;
    private final Clock clock;
    private final Random random = new Random();
    private final Map<String, double[]> state = new LinkedHashMap<>();   // symbol -> {price, seq, anchor}

    public TickSimulator(MarketClient marketClient, KafkaTemplate<String, Object> kafka, RefreshableProperties<AlertRuntimeProperties> runtime,
                         Clock clock) {
        this.marketClient = marketClient;
        this.kafka = kafka;
        this.runtime = runtime;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${stock.alert.simulator.interval}", initialDelay = 5000)
    public synchronized void tick() {
        if (state.isEmpty() && !init()) {
            return;
        }
        // 每一跳读一次运行时参数：Nacos 里改了波动率，下一跳就生效（不要在构造器里存成 final 字段）
        AlertRuntimeProperties.Simulator p = runtime.get().simulator();
        double sigma = p.volatility();
        double kappa = p.meanReversion();
        for (Map.Entry<String, double[]> e : state.entrySet()) {
            double[] s = e.getValue();
            s[0] = next(s[0], s[2], sigma, kappa, random.nextGaussian());
            s[1]++;
            PriceTick t = new PriceTick(e.getKey(), BigDecimal.valueOf(s[0]).setScale(4, RoundingMode.HALF_UP),
                    clock.instant(), (long) s[1], true);
            // 异步发送：模拟行情丢一跳无所谓，不为它阻塞；失败只记日志
            kafka.send(Topics.PRICE_TICKS, t.symbol(), t).whenComplete((r, ex) -> {
                if (ex != null) {
                    log.warn("send tick {} failed: {}", t.symbol(), ex.toString());
                }
            });
        }
    }

    /** 一步：随机扰动加上向锚点的回拉，在对数空间里计算，保证价格始终为正 */
    static double next(double price, double anchor, double sigma, double kappa, double gaussian) {
        return price * Math.exp(sigma * gaussian - kappa * Math.log(price / anchor));
    }

    private boolean init() {
        try {
            ApiResponse<List<MarketClient.LastClose>> resp = marketClient.lastCloses();
            if (resp == null || resp.data() == null || resp.data().isEmpty()) {
                return false;
            }
            resp.data().forEach(c -> state.put(c.symbol(), new double[]{c.close().doubleValue(), 0, c.close().doubleValue()}));
            log.info("tick simulator started: {} symbols from last closes of {}", state.size(),
                    resp.data().get(0).tradeDate());
            return true;
        } catch (RuntimeException e) {
            log.warn("tick simulator: cannot load last closes yet: {}", e.toString());
            return false;
        }
    }

    /** 当前模拟价（给接口和测试用） */
    public synchronized Map<String, Double> currentPrices() {
        Map<String, Double> m = new LinkedHashMap<>();
        state.forEach((k, v) -> m.put(k, v[0]));
        return m;
    }
}
