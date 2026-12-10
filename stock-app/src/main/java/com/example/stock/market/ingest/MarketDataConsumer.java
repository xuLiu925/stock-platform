package com.example.stock.market.ingest;

import com.example.stock.common.mq.MarketDataMessage;
import com.example.stock.market.service.DailyQueryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

/**
 * 消费采集服务发来的行情数据：写日线和拆股分红 → 让缓存失效 → 请求（合并后的）排行重建。
 * <p>
 * 幂等：写入是 upsert（唯一键 stock_id + trade_date），同一条消息消费两次结果一样；缓存失效是版本号 +1，多做一次也无害。
 * 失败（比如数据库暂时不可用）直接抛异常，RocketMQ 按 10s、30s、1min… 重投，16 次后进入死信队列。
 * <p>
 * 先写库、再让缓存失效（和单体时期顺序一样）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@RocketMQMessageListener(topic = MarketDataMessage.TOPIC, consumerGroup = "market-data-consumer")
public class MarketDataConsumer implements RocketMQListener<MarketDataMessage> {

    private final MarketDataWriter writer;
    private final DailyQueryService dailyQueryService;
    private final RankRebuildScheduler rankRebuildScheduler;

    @Override
    public void onMessage(MarketDataMessage msg) {
        long t0 = System.nanoTime();
        int bars = writer.saveBars(msg.stockId(), msg);
        int actions = writer.saveActions(msg.stockId(), msg);
        dailyQueryService.evict(msg.stockId());
        rankRebuildScheduler.request();
        log.info("market data {} from {} saved: {} bars, {} actions in {} ms (batch {}, task {})", msg.symbol(),
                msg.source(), bars, actions, (System.nanoTime() - t0) / 1_000_000, msg.batchId(), msg.taskId());
    }
}
