-- 先停止应用并备份。删除新增向量及未发布的失败试切，保留正式切片正文。
BEGIN;
DO $$ BEGIN
 IF EXISTS (SELECT 1 FROM knowledge_chunk_task WHERE status IN ('QUEUED','SPLITTING','PENDING','PROCESSING'))
 THEN RAISE EXCEPTION '仍有未完成任务'; END IF;
END $$;
DELETE FROM knowledge_chunk_task WHERE status='SPLIT_FAILED';
DROP INDEX IF EXISTS uq_chunk_split_owner;
UPDATE knowledge_chunk SET vector_status='PENDING' WHERE embedding IS NOT NULL;
ALTER TABLE knowledge_chunk DROP COLUMN embedding;
ALTER TABLE knowledge_chunk_preview DROP COLUMN embedding;
ALTER TABLE knowledge_chunk_task DROP COLUMN progress, DROP COLUMN embedded, DROP COLUMN send_failures,
 DROP CONSTRAINT knowledge_chunk_task_status_check, DROP CONSTRAINT knowledge_chunk_task_total_check,
 ADD CONSTRAINT knowledge_chunk_task_status_check CHECK (status IN ('PREVIEW','PENDING','PROCESSING','READY','FAILED')),
 ADD CONSTRAINT knowledge_chunk_task_total_check CHECK (total > 0);
COMMIT;
