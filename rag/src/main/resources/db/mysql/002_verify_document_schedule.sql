SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE, COLUMN_DEFAULT
FROM information_schema.COLUMNS
WHERE TABLE_SCHEMA = 'ragent' AND TABLE_NAME = 'knowledge_document'
  AND COLUMN_NAME IN ('schedule_enabled', 'schedule_cron');
-- 当前定时任务未实现，默认值应为 0；不输出文件内容或存储凭据。
SELECT schedule_enabled, COUNT(*) AS document_count
FROM ragent.knowledge_document GROUP BY schedule_enabled;
