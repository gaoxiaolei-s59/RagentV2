-- 先停旧 worker。任务表兼作本地消息表，旧任务与正式切片继续有效。
BEGIN;
ALTER TABLE knowledge_chunk_task
    DROP CONSTRAINT IF EXISTS knowledge_chunk_task_status_check,
    DROP CONSTRAINT IF EXISTS knowledge_chunk_task_total_check,
    ADD CONSTRAINT knowledge_chunk_task_status_check CHECK (status IN
        ('QUEUED','SPLITTING','SPLIT_FAILED','PREVIEW','PENDING','PROCESSING','READY','FAILED')),
    ADD CONSTRAINT knowledge_chunk_task_total_check CHECK (total > 0 OR
        (total = 0 AND status IN ('QUEUED','SPLITTING','SPLIT_FAILED'))),
    ADD COLUMN IF NOT EXISTS progress integer NOT NULL DEFAULT 0 CHECK (progress BETWEEN 0 AND 100),
    ADD COLUMN IF NOT EXISTS embedded integer NOT NULL DEFAULT 0 CHECK (embedded BETWEEN 0 AND total),
    ADD COLUMN IF NOT EXISTS send_failures integer NOT NULL DEFAULT 0;
CREATE UNIQUE INDEX IF NOT EXISTS uq_chunk_split_owner ON knowledge_chunk_task(document_id, owner_id)
    WHERE status IN ('QUEUED','SPLITTING');
ALTER TABLE knowledge_chunk_preview ADD COLUMN IF NOT EXISTS embedding vector(4096);
ALTER TABLE knowledge_chunk ADD COLUMN IF NOT EXISTS embedding vector(4096);
COMMENT ON COLUMN knowledge_chunk_task.progress IS '当前阶段的完成百分比，确认发布后从零开始';
COMMENT ON COLUMN knowledge_chunk_task.embedded IS '当前快照已提交向量的连续切片数';
COMMENT ON COLUMN knowledge_chunk_task.send_failures IS '连续投递失败次数';
COMMENT ON COLUMN knowledge_chunk_task.lease_until IS '排队时为允许补投的时间，执行时为工作租约截止时间';
COMMENT ON COLUMN knowledge_chunk_preview.embedding IS '确认后分批缓存的 Qwen3-VL-Embedding-8B 向量';
COMMENT ON COLUMN knowledge_chunk.embedding IS 'Qwen3-VL-Embedding-8B 文本向量，历史未向量化切片为空';
COMMIT;
