-- 股票表：symbol 唯一。日线表用 stock_id 关联而不是直接存 symbol，
-- 因为美股代码会改名（如 2022 年 FB -> META），改名时只需更新 stock 表一行。
CREATE TABLE stock (
    id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    symbol      VARCHAR(16)  NOT NULL COMMENT '代码，统一大写，如 AAPL、BRK.B',
    name        VARCHAR(128) NOT NULL,
    exchange    VARCHAR(16)  NOT NULL COMMENT 'NASDAQ / NYSE',
    currency    CHAR(3)      NOT NULL DEFAULT 'USD',
    status      TINYINT      NOT NULL DEFAULT 1 COMMENT '1=采集中 0=停用',
    created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_symbol (symbol)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '股票';

-- 日线表：唯一键 (stock_id, trade_date) 保证重复采集不产生重复数据，
-- 同时也是按"某只股票 + 日期区间"查询的索引（最左前缀）。
-- 价格统一为【不复权的原始价格】，复权在使用时用 corporate_action 计算。
CREATE TABLE stock_daily (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    stock_id     BIGINT UNSIGNED NOT NULL,
    trade_date   DATE            NOT NULL COMMENT '美东时间的交易日',
    open_price   DECIMAL(14, 4)  NOT NULL,
    high_price   DECIMAL(14, 4)  NOT NULL,
    low_price    DECIMAL(14, 4)  NOT NULL,
    close_price  DECIMAL(14, 4)  NOT NULL,
    volume       BIGINT UNSIGNED NOT NULL,
    source       VARCHAR(16)     NOT NULL COMMENT '数据来源 yahoo / sina',
    created_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_stock_date (stock_id, trade_date)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '日线（不复权）';

-- 公司行为：拆股和分红，用于计算复权价格。
CREATE TABLE corporate_action (
    id           BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    stock_id     BIGINT UNSIGNED NOT NULL,
    action_date  DATE            NOT NULL COMMENT '除权除息日（美东）',
    action_type  VARCHAR(16)     NOT NULL COMMENT 'SPLIT / DIVIDEND',
    value        DECIMAL(18, 8)  NOT NULL COMMENT 'SPLIT: 拆股比例（4 表示 1 拆 4）；DIVIDEND: 每股分红（美元）',
    source       VARCHAR(16)     NOT NULL,
    created_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at   DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_stock_date_type (stock_id, action_date, action_type)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '拆股/分红';

-- 采集任务记录：排查失败、观察耗时，也为以后断点续采做准备。
CREATE TABLE collect_task_log (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    batch_id      CHAR(36)        NOT NULL COMMENT '一次回补/更新的批次号',
    stock_id      BIGINT UNSIGNED NOT NULL,
    symbol        VARCHAR(16)     NOT NULL,
    task_type     VARCHAR(16)     NOT NULL COMMENT 'BACKFILL / DAILY',
    range_start   DATE            NOT NULL,
    range_end     DATE            NOT NULL,
    status        VARCHAR(16)     NOT NULL COMMENT 'PENDING / RUNNING / SUCCESS / FAILED / SKIPPED',
    source        VARCHAR(16)     NULL COMMENT '实际成功的数据源',
    bar_count     INT             NOT NULL DEFAULT 0,
    action_count  INT             NOT NULL DEFAULT 0,
    attempts      INT             NOT NULL DEFAULT 0,
    error_msg     VARCHAR(1000)   NULL,
    started_at    DATETIME(3)     NULL,
    finished_at   DATETIME(3)     NULL,
    created_at    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_batch (batch_id),
    KEY idx_stock_created (stock_id, created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '采集任务记录';
