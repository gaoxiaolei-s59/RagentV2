-- 在 002 之后执行。历史普通对话保留空值，无需回填或重建向量。
ALTER TABLE rag_chat_turn
    ADD COLUMN IF NOT EXISTS knowledge_base_id BIGINT,
    ADD COLUMN IF NOT EXISTS citations JSONB CHECK (jsonb_typeof(citations) = 'array');
COMMENT ON COLUMN rag_chat_turn.knowledge_base_id IS '本轮选定的知识库 ID，普通对话为空';
COMMENT ON COLUMN rag_chat_turn.citations IS '本轮实际引用的编号与来源快照，不保存切片正文或向量';
