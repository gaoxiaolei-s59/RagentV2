-- 应有 11 列、3 个外键，两条一致性检查应返回 0 行。核验不显示画像和对话原文。
SELECT table_name, column_name, data_type, is_nullable FROM information_schema.columns
WHERE table_schema = current_schema() AND table_name IN ('rag_conversation_summary', 'rag_user_profile')
ORDER BY table_name, ordinal_position;

SELECT table_name, constraint_name FROM information_schema.table_constraints
WHERE table_schema = current_schema() AND table_name IN ('rag_conversation_summary', 'rag_user_profile')
AND constraint_type = 'FOREIGN KEY';

SELECT s.conversation_id FROM rag_conversation_summary s
LEFT JOIN rag_conversation c ON c.id = s.conversation_id AND c.owner_id = s.owner_id
LEFT JOIN rag_chat_turn t ON t.task_id = s.last_task_id AND t.conversation_id = s.conversation_id
    AND t.seq = s.last_seq AND t.status = 'COMPLETED'
WHERE c.id IS NULL OR t.task_id IS NULL OR s.last_seq > c.last_seq;

SELECT user_id, memory_key FROM rag_user_profile GROUP BY user_id, memory_key HAVING count(*) > 1;
