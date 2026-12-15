-- 以下查询应返回 13 个字段（会话 5 个、问答轮次 8 个）、5 个索引，最后一条查询应返回 0 行。
SELECT table_name, column_name, data_type, is_nullable, column_default
FROM information_schema.columns
WHERE table_schema=current_schema() AND table_name IN ('rag_conversation', 'rag_chat_turn')
ORDER BY table_name, ordinal_position;

SELECT indexname, indexdef FROM pg_indexes
WHERE schemaname=current_schema() AND tablename IN ('rag_conversation', 'rag_chat_turn')
ORDER BY indexname;

SELECT t.conversation_id, t.seq FROM rag_chat_turn t
LEFT JOIN rag_conversation c ON c.id=t.conversation_id
WHERE c.id IS NULL OR t.seq > c.last_seq;
