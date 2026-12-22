-- 停止事务生产者与消费者，确认没有待回查半消息，备份凭证后再执行。
BEGIN;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM knowledge_chunk_task
               WHERE status IN ('QUEUED','SPLITTING','PENDING','PROCESSING')) THEN
        RAISE EXCEPTION '仍有活动的切片任务，禁止删除投递凭证';
    END IF;
END $$;
DROP TABLE IF EXISTS knowledge_chunk_event;
COMMIT;
