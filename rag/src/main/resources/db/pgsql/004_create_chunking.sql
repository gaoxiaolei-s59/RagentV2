-- 在 001 后执行。历史切片允许缺少来源位置和批次。
BEGIN;
ALTER TABLE knowledge_chunk
    ADD COLUMN IF NOT EXISTS batch_id BIGINT,
    ADD COLUMN IF NOT EXISTS start_page INTEGER,
    ADD COLUMN IF NOT EXISTS end_page INTEGER,
    ADD COLUMN IF NOT EXISTS heading TEXT,
    ADD COLUMN IF NOT EXISTS metadata JSONB;

CREATE TABLE IF NOT EXISTS knowledge_chunk_task (
    id BIGINT PRIMARY KEY,
    knowledge_base_id BIGINT NOT NULL,
    document_id BIGINT NOT NULL,
    owner_id VARCHAR(255) NOT NULL,
    source_hash CHAR(64) NOT NULL,
    previous_batch_id BIGINT,
    strategy VARCHAR(24) NOT NULL,
    chunk_size INTEGER NOT NULL CHECK (chunk_size BETWEEN 1 AND 100000),
    chunk_overlap INTEGER NOT NULL CHECK (chunk_overlap >= 0 AND chunk_overlap < chunk_size),
    clean_text BOOLEAN NOT NULL,
    total INTEGER NOT NULL CHECK (total > 0),
    status VARCHAR(16) NOT NULL CHECK (status IN ('PREVIEW','PENDING','PROCESSING','READY','FAILED')),
    error_message VARCHAR(512),
    attempt INTEGER NOT NULL DEFAULT 0,
    lease_until TIMESTAMPTZ,
    expires_at TIMESTAMPTZ,
    create_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY(document_id, knowledge_base_id) REFERENCES knowledge_document(id, knowledge_base_id)
);
CREATE UNIQUE INDEX IF NOT EXISTS uq_chunk_active_document ON knowledge_chunk_task (document_id)
    WHERE status IN ('PENDING','PROCESSING');
CREATE INDEX IF NOT EXISTS idx_chunk_dispatch ON knowledge_chunk_task (status, lease_until, create_time);
CREATE INDEX IF NOT EXISTS idx_chunk_expiration ON knowledge_chunk_task (expires_at);
CREATE TABLE IF NOT EXISTS knowledge_chunk_preview (
    id BIGINT PRIMARY KEY,
    task_id BIGINT NOT NULL REFERENCES knowledge_chunk_task(id) ON DELETE CASCADE,
    chunk_no INTEGER NOT NULL CHECK (chunk_no > 0),
    content TEXT NOT NULL,
    token_count INTEGER NOT NULL CHECK (token_count >= 0),
    content_hash CHAR(64) NOT NULL,
    start_page INTEGER,
    end_page INTEGER,
    heading TEXT,
    metadata JSONB,
    UNIQUE(task_id, chunk_no)
);
COMMENT ON TABLE knowledge_chunk_task IS '同一 ID 标识一次预览和该预览确认后的发布任务';
COMMENT ON COLUMN knowledge_chunk_task.attempt IS '每次领取递增，用于拒绝超时工作线程的迟到写入';
COMMENT ON TABLE knowledge_chunk_preview IS '按任务存储的只读快照，未确认时默认保留 24 小时';
COMMIT;
