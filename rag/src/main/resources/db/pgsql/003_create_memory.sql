-- 在用户表和会话表之后执行。用户画像独立于单个会话，摘要随所属会话删除。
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

CREATE TABLE IF NOT EXISTS rag_user_profile (
    id BIGINT PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL REFERENCES t_user(id) ON DELETE CASCADE,
    memory_key VARCHAR(40) NOT NULL,
    memory_value VARCHAR(160),
    source_time TIMESTAMPTZ(6) NOT NULL,
    UNIQUE (user_id, memory_key)
);
COMMENT ON TABLE rag_user_profile IS '用户明确保存的结构化画像，按用户和字段隔离';
COMMENT ON COLUMN rag_user_profile.memory_value IS '清除后置空，仅保留时间以拒绝迟到的旧写入';
COMMENT ON COLUMN rag_user_profile.source_time IS '手动修改时间或来源问题创建时间，较新的输入优先';
