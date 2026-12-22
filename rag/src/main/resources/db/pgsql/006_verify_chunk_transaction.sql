SELECT column_name, data_type, is_nullable, column_default
FROM information_schema.columns
WHERE table_schema = current_schema() AND table_name = 'knowledge_chunk_event'
ORDER BY ordinal_position;
SELECT conname, pg_get_constraintdef(oid) FROM pg_constraint
WHERE conrelid = 'knowledge_chunk_event'::regclass;
SELECT indexname FROM pg_indexes
WHERE schemaname = current_schema() AND tablename = 'knowledge_chunk_event';
-- 正常情况下为空。
SELECT e.event_id FROM knowledge_chunk_event e
LEFT JOIN knowledge_chunk_task t ON e.task_id = t.id
WHERE t.id IS NULL OR e.attempt > t.attempt;
