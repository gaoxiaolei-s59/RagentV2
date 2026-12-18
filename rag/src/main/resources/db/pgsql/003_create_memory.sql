-- 在会话表和问答轮次表之后执行。摘要随所属会话删除。
CREATE TABLE IF NOT EXISTS rag_conversation_summary (
    conversation_id VARCHAR(128) PRIMARY KEY REFERENCES rag_conversation(id) ON DELETE CASCADE,
    owner_id VARCHAR(255) NOT NULL,
    last_seq BIGINT NOT NULL CHECK (last_seq > 0),
    last_task_id VARCHAR(64) NOT NULL REFERENCES rag_chat_turn(task_id) ON DELETE CASCADE,
    summary TEXT NOT NULL CHECK (btrim(summary) <> ''),
    updated_at TIMESTAMPTZ(3) NOT NULL DEFAULT clock_timestamp()
);
COMMENT ON COLUMN rag_conversation_summary.last_seq IS '摘要覆盖到的最后一轮，兼作并发更新的版本号';
COMMENT ON COLUMN rag_conversation_summary.last_task_id IS '原始轮次的任务，防止会话删除后同 ID 重建时写入旧摘要';
