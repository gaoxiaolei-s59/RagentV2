-- 在目标 schema 中执行。会话内序号由 PostgreSQL UPSERT 原子分配。
CREATE TABLE IF NOT EXISTS rag_conversation (
    id          VARCHAR(128) PRIMARY KEY,
    owner_id    VARCHAR(255) NOT NULL,
    title       VARCHAR(128) NOT NULL,
    last_seq    BIGINT NOT NULL DEFAULT 0 CHECK (last_seq >= 0),
    updated_at  TIMESTAMPTZ(3) NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX IF NOT EXISTS idx_rag_conversation_owner ON rag_conversation(owner_id, updated_at DESC, id);

CREATE TABLE IF NOT EXISTS rag_chat_turn (
    conversation_id VARCHAR(128) NOT NULL REFERENCES rag_conversation(id) ON DELETE CASCADE,
    seq             BIGINT NOT NULL CHECK (seq > 0),
    task_id         VARCHAR(64) NOT NULL UNIQUE,
    trace_id        VARCHAR(64) NOT NULL,
    question        TEXT NOT NULL,
    answer          TEXT NOT NULL DEFAULT '',
    status          VARCHAR(16) NOT NULL DEFAULT 'GENERATING'
                    CHECK (status IN ('GENERATING', 'COMPLETED', 'CANCELLED', 'FAILED', 'TIMEOUT')),
    created_at      TIMESTAMPTZ(3) NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (conversation_id, seq)
);
CREATE INDEX IF NOT EXISTS idx_rag_chat_turn_completed ON rag_chat_turn(conversation_id, seq DESC)
    WHERE status='COMPLETED' AND answer<>'';

COMMENT ON TABLE rag_conversation IS '问答会话。owner_id 区分登录用户和匿名会话';
COMMENT ON COLUMN rag_conversation.last_seq IS '已分配的最大轮次序号';
COMMENT ON TABLE rag_chat_turn IS '每条记录对应一轮用户提问与模型回答';
COMMENT ON COLUMN rag_chat_turn.answer IS '仅保存回答正文，取消或失败时可能只有部分内容';
COMMENT ON COLUMN rag_chat_turn.status IS '只有 COMPLETED 且有正文的轮次参与短期记忆';
