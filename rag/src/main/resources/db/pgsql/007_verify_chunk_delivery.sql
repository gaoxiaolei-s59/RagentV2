-- 应有三个字段、一个补偿索引，下面的异常任务查询应为空。
SELECT column_name, data_type, is_nullable FROM information_schema.columns
WHERE table_schema = current_schema() AND table_name = 'knowledge_chunk_task'
  AND column_name IN ('message_status','next_retry_time','send_token');
SELECT indexdef FROM pg_indexes WHERE schemaname = current_schema() AND indexname = 'idx_chunk_delivery';
SELECT id, status, message_status, next_retry_time, lease_until
FROM knowledge_chunk_task
WHERE (status IN ('QUEUED','PENDING') AND (next_retry_time IS NULL OR message_status = 'FAILED'))
   OR (message_status = 'SENDING') <> (send_token IS NOT NULL)
   OR (status NOT IN ('QUEUED','PENDING') AND next_retry_time IS NOT NULL);
