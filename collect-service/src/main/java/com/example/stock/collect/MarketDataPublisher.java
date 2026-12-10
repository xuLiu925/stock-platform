package com.example.stock.collect;

import com.example.stock.collect.config.CollectProperties;
import com.example.stock.collect.entity.CollectTaskLog;
import com.example.stock.common.mq.MarketDataMessage;
import com.example.stock.datasource.HistoryData;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

/**
 * 把一只股票的采集结果发给行情服务（Topic market-data，消息 Key 是股票代码，方便在控制台按代码查）。
 * <p>
 * 同步发送，等 Broker 确认（SEND_OK）才算这只股票采集成功：Broker 已经刷盘，行情服务暂时不在线也不会丢，
 * 等它上线后接着消费。发送失败抛异常，这只股票的采集任务记为 FAILED，下次每日更新会从库里最后一天重新采。
 * <p>
 * 没有用事务消息：发送之前没有要一起提交的本地数据库操作（任务日志只是记录，丢一条状态更新不影响数据）。
 */
@Slf4j
@Component
public class MarketDataPublisher {

    private final RocketMQTemplate rocketMQTemplate;
    private final long timeoutMs;

    public MarketDataPublisher(RocketMQTemplate rocketMQTemplate, CollectProperties props) {
        this.rocketMQTemplate = rocketMQTemplate;
        this.timeoutMs = props.collect().sendTimeout().toMillis();
    }

    public void publish(CollectTaskLog task, HistoryData data) {
        MarketDataMessage msg = new MarketDataMessage(task.getBatchId(), task.getId(), task.getStockId(),
                task.getSymbol(), data.source(),
                data.bars().stream().map(b -> new MarketDataMessage.Bar(b.date(), b.open(), b.high(), b.low(),
                        b.close(), b.volume())).toList(),
                data.actions().stream().map(a -> new MarketDataMessage.Action(a.date(), a.type(), a.value())).toList());
        SendResult r = rocketMQTemplate.syncSend(MarketDataMessage.TOPIC,
                MessageBuilder.withPayload(msg).setHeader("KEYS", task.getSymbol()).build(), timeoutMs);
        if (r.getSendStatus() != SendStatus.SEND_OK) {
            // FLUSH_DISK_TIMEOUT 等：消息可能已经存下了，但没有确认刷盘，按失败处理，下次重新采（写入是幂等的）
            throw new IllegalStateException("send market data " + task.getSymbol() + " status " + r.getSendStatus());
        }
        log.debug("market data {} sent: {} bars, msgId {}", task.getSymbol(), msg.bars().size(), r.getMsgId());
    }
}
