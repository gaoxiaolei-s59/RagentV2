-- 摘要表应有 6 列和 2 个外键，最后的一致性检查应返回 0 行。
SELECT table_name, column_name, data_type, is_nullable FROM information_schema.columns
WHERE table_schema = current_schema() AND table_name = 'rag_conversation_summary'
ORDER BY table_name, ordinal_position;

SELECT table_name, constraint_name FROM information_schema.table_constraints
WHERE table_schema = current_schema() AND table_name = 'rag_conversation_summary'
AND constraint_type = 'FOREIGN KEY';

SELECT s.conversation_id FROM rag_conversation_summary s
LEFT JOIN rag_conversation c ON c.id = s.conversation_id AND c.owner_id = s.owner_id
LEFT JOIN rag_chat_turn t ON t.task_id = s.last_task_id AND t.conversation_id = s.conversation_id
    AND t.seq = s.last_seq AND t.status = 'COMPLETED'
WHERE c.id IS NULL OR t.task_id IS NULL OR s.last_seq > c.last_seq;
