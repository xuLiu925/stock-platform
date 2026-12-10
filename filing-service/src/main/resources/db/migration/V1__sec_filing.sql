-- 公告服务的表（拆服务前是单体的 V4__sec_filing.sql 和 V5__chunker_version.sql，合并成最终结构）。
-- 公告服务用自己的 Flyway 历史表 flyway_schema_history_filing，和单体的 flyway_schema_history 分开。
-- 用 CREATE TABLE IF NOT EXISTS：已有的库（单体时期建好的表）执行这个脚本什么也不做，新库则建出完整的表。
-- SEC 公告元数据。MySQL 是权威数据，ES 里的切块索引是派生数据：索引坏了可以从这里重建，不用再去 SEC 抓。
CREATE TABLE IF NOT EXISTS sec_filing (
    id            BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    symbol        VARCHAR(16)     NOT NULL,
    cik           INT UNSIGNED    NOT NULL COMMENT 'SEC 公司编号',
    company       VARCHAR(128)    NOT NULL,
    accession_no  CHAR(20)        NOT NULL COMMENT 'SEC 公告编号，如 0000320193-25-000079；重复抓取靠它去重',
    form          VARCHAR(10)     NOT NULL COMMENT '10-K / 10-Q / 8-K',
    filing_date   DATE            NOT NULL COMMENT '提交日期',
    report_date   DATE            NULL COMMENT '报告期末',
    primary_doc   VARCHAR(128)    NOT NULL,
    url           VARCHAR(255)    NOT NULL,
    items         VARCHAR(64)     NULL COMMENT '8-K 的事项编号，如 2.02,9.01',
    section_count INT             NOT NULL DEFAULT 0,
    char_count    INT             NOT NULL DEFAULT 0,
    status        VARCHAR(16)     NOT NULL COMMENT 'FETCHED（已抓取待索引） / INDEXED / FAILED',
    chunk_count   INT             NULL,
    embed_model   VARCHAR(64)     NULL COMMENT '建索引时用的向量模型；换模型要重新向量化',
    chunker_version INT           NULL COMMENT '建索引时的切块规则版本，NULL 为第 1 版',
    error_msg     VARCHAR(1000)   NULL,
    indexed_at    DATETIME(3)     NULL,
    created_at    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at    DATETIME(3)     NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_accession (accession_no),
    KEY idx_symbol_date (symbol, filing_date),
    KEY idx_status_updated (status, updated_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'SEC 公告';

-- 公告正文（按章节）单独一张表：10-K 正文几百 KB，放在主表里会拖慢列表查询（大字段拆表）。
CREATE TABLE IF NOT EXISTS sec_filing_content (
    filing_id BIGINT UNSIGNED NOT NULL,
    sections  LONGTEXT        NOT NULL COMMENT 'JSON 数组：[{"name": "Part I Item 1A Risk Factors", "text": "..."}]',
    PRIMARY KEY (filing_id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COMMENT = 'SEC 公告正文';
