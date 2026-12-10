-- 采集服务的表（拆服务前在单体的 V1__init_schema.sql 里）。采集服务用自己的 Flyway 历史表 flyway_schema_history_collect。
-- IF NOT EXISTS：已有的库（单体时期建好的表）执行这个脚本什么也不做。
-- 注意：单体的 V1 也会建这张表（已执行过的脚本不能改），全新的库要先启动行情服务、再启动采集服务。
CREATE TABLE IF NOT EXISTS collect_task_log (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    batch_id      CHAR(36)        NOT NULL COMMENT '一次回补/更新的批次号',
    stock_id      BIGINT UNSIGNED NOT NULL COMMENT '行情服务 stock 表的 ID（只是引用，不建外键）',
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
