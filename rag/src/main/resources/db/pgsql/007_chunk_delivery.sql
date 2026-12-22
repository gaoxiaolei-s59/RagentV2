-- 先停止旧生产者和消费者。支持从 005 或 006 升级，新环境无需执行 006。
BEGIN;
ALTER TABLE knowledge_chunk_task
    ADD COLUMN IF NOT EXISTS message_status VARCHAR(12)
        CHECK (message_status IN ('PENDING','SENDING','SENT','FAILED')),
    ADD COLUMN IF NOT EXISTS next_retry_time TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS send_token VARCHAR(36);

-- 旧 Topic 不再订阅。等待中的任务从新 Topic 补投，执行中的任务保留原执行租约。
-- 重跑迁移时不覆盖已写入的投递状态、退避时间或令牌。
UPDATE knowledge_chunk_task
SET message_status = CASE WHEN status IN ('QUEUED','PENDING') THEN 'PENDING' ELSE 'SENT' END,
    next_retry_time = CASE WHEN status IN ('QUEUED','PENDING') THEN CURRENT_TIMESTAMP END,
    lease_until = CASE WHEN status IN ('SPLITTING','PROCESSING') THEN lease_until END,
    send_failures = 0
WHERE message_status IS NULL;
ALTER TABLE knowledge_chunk_task ALTER COLUMN message_status SET NOT NULL;
CREATE INDEX IF NOT EXISTS idx_chunk_delivery
    ON knowledge_chunk_task(status, next_retry_time, id)
    WHERE status IN ('QUEUED','PENDING');
COMMENT ON COLUMN knowledge_chunk_task.message_status IS '当前阶段的消息投递状态，独立于切片业务状态';
COMMENT ON COLUMN knowledge_chunk_task.next_retry_time IS '待投递时为下次尝试时间，发送中为领取截止时间，已发送时为等待消费截止时间';
COMMENT ON COLUMN knowledge_chunk_task.send_token IS '每次领取发送资格生成的 UUID，防止迟到的发送结果覆盖新一轮投递';
COMMENT ON COLUMN knowledge_chunk_task.lease_until IS '消费者执行租约，到期后可重新投递';

-- 仅移除当前 schema 内没有历史数据的旧凭证表。非空表留给运维备份，应用不再读写。
DO $$
DECLARE
    legacy_table REGCLASS := to_regclass(format('%I.knowledge_chunk_event', current_schema()));
    has_history BOOLEAN;
BEGIN
    IF legacy_table IS NOT NULL THEN
        EXECUTE format('LOCK TABLE %s IN ACCESS EXCLUSIVE MODE', legacy_table);
        EXECUTE format('SELECT EXISTS (SELECT 1 FROM %s)', legacy_table) INTO has_history;
        IF NOT has_history THEN
            EXECUTE format('DROP TABLE %s', legacy_table);
        END IF;
    END IF;
END $$;
COMMIT;
