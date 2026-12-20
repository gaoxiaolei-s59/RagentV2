-- 停止任务并备份后执行。保留正式切片正文，清除预览、发布历史和新增来源信息。
BEGIN;
DROP TABLE IF EXISTS knowledge_chunk_preview;
DROP TABLE IF EXISTS knowledge_chunk_task;
ALTER TABLE knowledge_chunk DROP COLUMN IF EXISTS batch_id, DROP COLUMN IF EXISTS start_page,
    DROP COLUMN IF EXISTS end_page, DROP COLUMN IF EXISTS heading, DROP COLUMN IF EXISTS metadata;
COMMIT;
