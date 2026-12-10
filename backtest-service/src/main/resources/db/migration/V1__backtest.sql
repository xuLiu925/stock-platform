-- 回测服务的表（拆服务前是单体的 V3__backtest.sql）。回测服务用自己的 Flyway 历史表 flyway_schema_history_backtest。
-- 用 CREATE TABLE IF NOT EXISTS：已有的库（单体时期建好的表）执行这个脚本什么也不做，新库则建出完整的表。
-- 回测任务。id 用雪花算法在应用里生成（MyBatis-Plus ASSIGN_ID），而不是自增：
-- 事务消息要先发半消息、再插入任务，消息体里需要提前知道任务 ID。
CREATE TABLE IF NOT EXISTS backtest_task (
    id             BIGINT UNSIGNED NOT NULL,
    user_id        BIGINT UNSIGNED NOT NULL,
    request_id     VARCHAR(64)     NOT NULL COMMENT '幂等键：同一用户同一 request_id 只会创建一个任务',
    strategy       VARCHAR(32)     NOT NULL,
    params         JSON            NOT NULL COMMENT '策略参数（已合并默认值）',
    symbols        VARCHAR(512)    NOT NULL COMMENT '逗号分隔',
    start_date     DATE            NOT NULL,
    end_date       DATE            NOT NULL,
    initial_cash   DECIMAL(18, 2)  NOT NULL,
    fee_rate       DECIMAL(8, 6)   NOT NULL COMMENT '手续费率，按成交额',
    slippage_rate  DECIMAL(8, 6)   NOT NULL COMMENT '滑点，买入价上浮、卖出价下浮的比例',
    status         VARCHAR(16)     NOT NULL COMMENT 'PENDING / RUNNING / SUCCESS / FAILED',
    attempts       INT             NOT NULL DEFAULT 0 COMMENT '第几次执行；完成时校验，防止过期的执行者覆盖结果',
    error_msg      VARCHAR(1000)   NULL,
    started_at     DATETIME(3)     NULL COMMENT '本次执行开始时间（UTC），超过租约视为执行者已挂',
    finished_at    DATETIME(3)     NULL,
    created_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at     DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_request (user_id, request_id),
    KEY idx_user_created (user_id, created_at),
    KEY idx_status_updated (status, updated_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '回测任务';

-- 回测报告，一个任务一份（主键就是 task_id，重复写入会冲突）。
CREATE TABLE IF NOT EXISTS backtest_report (
    task_id           BIGINT UNSIGNED NOT NULL,
    total_return      DECIMAL(12, 6)  NOT NULL COMMENT '0.25 表示 +25%',
    annual_return     DECIMAL(12, 6)  NOT NULL,
    max_drawdown      DECIMAL(12, 6)  NOT NULL COMMENT '正数，0.30 表示最大回撤 30%',
    max_dd_peak       DATE            NULL,
    max_dd_trough     DATE            NULL,
    sharpe            DECIMAL(10, 4)  NULL COMMENT '日收益年化，无风险利率按 0',
    volatility        DECIMAL(12, 6)  NULL COMMENT '年化波动率',
    trade_count       INT             NOT NULL COMMENT '已平仓交易数',
    win_rate          DECIMAL(8, 4)   NULL,
    final_equity      DECIMAL(18, 2)  NOT NULL,
    benchmark_return  DECIMAL(12, 6)  NOT NULL COMMENT '同一组股票买入持有的总收益',
    benchmark_max_dd  DECIMAL(12, 6)  NOT NULL,
    per_symbol        JSON            NOT NULL,
    equity_curve      JSON            NOT NULL COMMENT '[[日期, 策略净值, 基准净值], ...]',
    trades            JSON            NOT NULL COMMENT '成交明细（最多保存若干条）',
    elapsed_ms        INT             NOT NULL,
    created_at        DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (task_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = '回测报告';
