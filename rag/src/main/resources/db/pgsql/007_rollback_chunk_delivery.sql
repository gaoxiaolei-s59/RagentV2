-- 停止新版本并备份后执行。回退到事务消息版时，还需运行 006_chunk_transaction.sql 并恢复原 Topic。
BEGIN;
LOCK TABLE knowledge_chunk_task IN ACCESS EXCLUSIVE MODE;
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM knowledge_chunk_task
               WHERE status IN ('QUEUED','SPLITTING','PENDING','PROCESSING')) THEN
        RAISE EXCEPTION '仍有活动的切片任务，暂停回退';
    END IF;
END $$;
DROP INDEX IF EXISTS idx_chunk_delivery;
ALTER TABLE knowledge_chunk_task
    DROP COLUMN IF EXISTS message_status,
    DROP COLUMN IF EXISTS next_retry_time,
    DROP COLUMN IF EXISTS send_token;
COMMENT ON COLUMN knowledge_chunk_task.lease_until IS '排队时为允许补投的时间，执行时为工作租约截止时间';
COMMIT;
