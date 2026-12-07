-- 手动回滚：先回退不再映射这两列的实体代码，并备份字段值，再执行。
-- 不会删除文档原记录，但会永久丢弃定时配置。
ALTER TABLE ragent.knowledge_document DROP COLUMN schedule_cron, DROP COLUMN schedule_enabled;
