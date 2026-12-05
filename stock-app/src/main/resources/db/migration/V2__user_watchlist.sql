-- 自选股。还没有用户系统，user_id 先由请求头 X-User-Id 模拟，第 5 阶段接入网关鉴权。
-- MySQL 是数据的唯一来源，Redis 里的 SET 只是缓存。
CREATE TABLE user_watchlist (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id     BIGINT UNSIGNED NOT NULL,
    stock_id    BIGINT UNSIGNED NOT NULL,
    created_at  DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_stock (user_id, stock_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '自选股';
