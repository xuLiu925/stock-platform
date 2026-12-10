package com.example.stock.alert.sim;

import com.example.stock.alert.client.MarketClient;
import com.example.stock.alert.config.AlertProperties;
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
 * 模拟盘中行情：以最近一个交易日的收盘价为起点做几何随机游走（每跳 price *= exp(σ·N(0,1))），
 * 每隔 interval 给每只股票推一跳到 price-ticks，Key 是股票代码。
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
    private final double sigma;
    private final Clock clock;
    private final Random random = new Random();
    private final Map<String, double[]> state = new LinkedHashMap<>();   // symbol -> {price, seq}

    public TickSimulator(MarketClient marketClient, KafkaTemplate<String, Object> kafka, AlertProperties props,
                         Clock clock) {
        this.marketClient = marketClient;
        this.kafka = kafka;
        this.sigma = props.simulator().volatility();
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${stock.alert.simulator.interval}", initialDelay = 5000)
    public synchronized void tick() {
        if (state.isEmpty() && !init()) {
            return;
        }
        for (Map.Entry<String, double[]> e : state.entrySet()) {
            double[] s = e.getValue();
            s[0] = next(s[0], sigma, random.nextGaussian());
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

    /** 几何随机游走的一步，保证价格始终为正 */
    static double next(double price, double sigma, double gaussian) {
        return price * Math.exp(sigma * gaussian);
    }

    private boolean init() {
        try {
            ApiResponse<List<MarketClient.LastClose>> resp = marketClient.lastCloses();
            if (resp == null || resp.data() == null || resp.data().isEmpty()) {
                return false;
            }
            resp.data().forEach(c -> state.put(c.symbol(), new double[]{c.close().doubleValue(), 0}));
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
