package com.example.stock.alert.mq;

/** Kafka Topic 名称。分区数在 KafkaTopicsConfig 里随应用启动创建 */
public final class Topics {

    /** 模拟行情：Key = 股票代码，同一只股票总在同一个分区，消费时按时间顺序处理 */
    public static final String PRICE_TICKS = "price-ticks";
    /** 提醒通知：Key = 用户 ID */
    public static final String ALERT_NOTIFICATIONS = "alert-notifications";

    private Topics() {
    }
}
