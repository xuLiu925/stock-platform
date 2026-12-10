-- 价格提醒服务的表，独立的 Flyway 历史表 flyway_schema_history_alert。

-- 用户设置的提醒：价格高于 / 低于目标价时提醒一次（触发后状态变为 TRIGGERED，不再重复提醒）
CREATE TABLE IF NOT EXISTS price_alert (
    id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id         BIGINT UNSIGNED NOT NULL,
    symbol          VARCHAR(16)     NOT NULL,
    direction       VARCHAR(8)      NOT NULL COMMENT 'ABOVE：价格 >= 目标价；BELOW：价格 <= 目标价',
    target_price    DECIMAL(18, 4)  NOT NULL,
    status          VARCHAR(16)     NOT NULL COMMENT 'ACTIVE / TRIGGERED / CANCELLED',
    triggered_price DECIMAL(18, 4)  NULL,
    triggered_at    DATETIME(3)     NULL,
    created_at      DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_status_symbol (status, symbol) COMMENT '加载生效中的提醒',
    KEY idx_user (user_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '价格提醒';

-- 已发出的通知。alert_id 唯一：通知消息重复消费（至少一次投递）时只保留一条
CREATE TABLE IF NOT EXISTS alert_notification (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    alert_id     BIGINT UNSIGNED NOT NULL,
    user_id      BIGINT UNSIGNED NOT NULL,
    symbol       VARCHAR(16)     NOT NULL,
    message      VARCHAR(255)    NOT NULL,
    tick_time    DATETIME(3)     NOT NULL COMMENT '触发提醒的那一跳行情的时间',
    created_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_alert (alert_id),
    KEY idx_user (user_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '提醒通知';
