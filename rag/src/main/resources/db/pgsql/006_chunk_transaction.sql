-- 一行就是一次已提交的投递。事务回滚时不会留下记录，历史任务无需回填。
BEGIN;
CREATE TABLE IF NOT EXISTS knowledge_chunk_event (
    event_id VARCHAR(36) PRIMARY KEY,
    task_id BIGINT NOT NULL REFERENCES knowledge_chunk_task(id) ON DELETE CASCADE,
    stage VARCHAR(16) NOT NULL CHECK (stage IN ('PREVIEW', 'EMBEDDING')),
    attempt INTEGER NOT NULL CHECK (attempt >= 0),
    create_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_chunk_event_task ON knowledge_chunk_event(task_id, create_time);
COMMENT ON TABLE knowledge_chunk_event IS '切片与向量化的 RocketMQ 本地事务提交凭证';
COMMENT ON COLUMN knowledge_chunk_event.event_id IS '每次半消息唯一的 UUID，也是消息键和正文';
COMMENT ON COLUMN knowledge_chunk_event.task_id IS '所属切片任务，删除任务时级联删除凭证';
COMMENT ON COLUMN knowledge_chunk_event.stage IS '投递阶段，PREVIEW 试切，EMBEDDING 向量化入库';
COMMENT ON COLUMN knowledge_chunk_event.attempt IS '投递时的领取代次，消费时校验';
COMMENT ON COLUMN knowledge_chunk_event.create_time IS '本地投递事务开始时间';
COMMIT;
