-- 补齐现有 KnowledgeDocument 实体中的字段；不启用或执行定时解析任务。
-- 在已有库运行；可重复执行，不修改已存在字段及数据。
USE ragent;
SET @schedule_enabled_ddl = IF(
    EXISTS(SELECT 1 FROM information_schema.COLUMNS
           WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knowledge_document' AND COLUMN_NAME = 'schedule_enabled'),
    'SELECT 1',
    'ALTER TABLE knowledge_document ADD COLUMN schedule_enabled TINYINT NOT NULL DEFAULT 0 COMMENT ''定时解析开关：0禁用，1启用''');
PREPARE schedule_statement FROM @schedule_enabled_ddl;
EXECUTE schedule_statement;
DEALLOCATE PREPARE schedule_statement;

SET @schedule_cron_ddl = IF(
    EXISTS(SELECT 1 FROM information_schema.COLUMNS
           WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knowledge_document' AND COLUMN_NAME = 'schedule_cron'),
    'SELECT 1',
    'ALTER TABLE knowledge_document ADD COLUMN schedule_cron VARCHAR(128) NULL COMMENT ''预留定时解析cron表达式''');
PREPARE schedule_statement FROM @schedule_cron_ddl;
EXECUTE schedule_statement;
DEALLOCATE PREPARE schedule_statement;
