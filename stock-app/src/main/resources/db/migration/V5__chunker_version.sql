-- 切块规则的版本。规则变了（例如表格每块重复表头），旧公告要重新切块、重新向量化；NULL 表示第 1 版
ALTER TABLE sec_filing
    ADD COLUMN chunker_version INT NULL COMMENT '建索引时的切块规则版本，NULL 为第 1 版' AFTER embed_model;
