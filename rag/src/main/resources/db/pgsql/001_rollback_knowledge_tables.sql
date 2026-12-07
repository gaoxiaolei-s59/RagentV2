-- 手动回滚：停止应用，备份 ragent_v2 后才能执行；永久删除本项目数据。
-- 不删除旧 ragent 数据库、pgvector 扩展或其他项目表。
BEGIN;
DROP TABLE IF EXISTS knowledge_chunk;
DROP TABLE IF EXISTS knowledge_document;
DROP TABLE IF EXISTS knowledge_base;
COMMIT;
