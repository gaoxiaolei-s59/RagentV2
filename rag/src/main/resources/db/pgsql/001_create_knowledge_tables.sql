-- PostgreSQL 16 + pgvector；先创建并连接独立数据库 ragent_v2，再执行本文件。
BEGIN;
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS knowledge_base (
    id BIGINT NOT NULL,
    name VARCHAR(255) NOT NULL,
    description TEXT NULL,
    embedding_model_id VARCHAR(128) NULL,
    embedding_dimension INT NULL,
    chunk_size INT NOT NULL DEFAULT 800,
    chunk_overlap INT NOT NULL DEFAULT 100,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    del_flag SMALLINT NOT NULL DEFAULT 0,
    create_time TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT chk_kb_chunk_size CHECK (chunk_size > 0),
    CONSTRAINT chk_kb_chunk_overlap CHECK (chunk_overlap >= 0 AND chunk_overlap < chunk_size),
    CONSTRAINT chk_kb_dimension CHECK (embedding_dimension IS NULL OR embedding_dimension > 0),
    CONSTRAINT chk_kb_deleted CHECK (del_flag IN (0, 1))
);

CREATE TABLE IF NOT EXISTS knowledge_document (
    id BIGINT NOT NULL,
    knowledge_base_id BIGINT NOT NULL,
    name VARCHAR(255) NOT NULL,
    original_filename VARCHAR(512) NOT NULL,
    file_extension VARCHAR(32) NOT NULL,
    content_type VARCHAR(255) NOT NULL,
    file_size BIGINT NOT NULL,
    storage_key VARCHAR(1024) NOT NULL,
    sha256 CHAR(64) NOT NULL,
    schedule_enabled SMALLINT NOT NULL DEFAULT 0,
    schedule_cron VARCHAR(128) NULL,
    process_status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    error_message VARCHAR(2048) NULL,
    chunk_size INT NOT NULL,
    chunk_overlap INT NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    del_flag SMALLINT NOT NULL DEFAULT 0,
    create_time TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    -- 供切片复合外键使用，保证切片与所属文档位于同一知识库。
    UNIQUE (id, knowledge_base_id),
    CONSTRAINT fk_document_base FOREIGN KEY (knowledge_base_id) REFERENCES knowledge_base (id),
    CONSTRAINT chk_doc_file_size CHECK (file_size >= 0),
    CONSTRAINT chk_doc_chunk_size CHECK (chunk_size > 0),
    CONSTRAINT chk_doc_chunk_overlap CHECK (chunk_overlap >= 0 AND chunk_overlap < chunk_size),
    CONSTRAINT chk_doc_process CHECK (process_status IN ('PENDING', 'PROCESSING', 'READY', 'FAILED')),
    CONSTRAINT chk_doc_deleted CHECK (del_flag IN (0, 1))
);

CREATE TABLE IF NOT EXISTS knowledge_chunk (
    id BIGINT NOT NULL,
    knowledge_base_id BIGINT NOT NULL,
    document_id BIGINT NOT NULL,
    chunk_no INT NOT NULL,
    content TEXT NOT NULL,
    token_count INT NOT NULL DEFAULT 0,
    content_hash CHAR(64) NOT NULL,
    vector_status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    error_message VARCHAR(2048) NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    del_flag SMALLINT NOT NULL DEFAULT 0,
    create_time TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    update_time TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    CONSTRAINT fk_chunk_document FOREIGN KEY (document_id, knowledge_base_id)
        REFERENCES knowledge_document (id, knowledge_base_id),
    CONSTRAINT chk_chunk_no CHECK (chunk_no > 0),
    CONSTRAINT chk_chunk_tokens CHECK (token_count >= 0),
    CONSTRAINT chk_chunk_vector CHECK (vector_status IN ('PENDING', 'INDEXING', 'READY', 'FAILED')),
    CONSTRAINT chk_chunk_deleted CHECK (del_flag IN (0, 1))
);

CREATE INDEX IF NOT EXISTS idx_kb_page ON knowledge_base (del_flag, enabled, create_time, id);
CREATE INDEX IF NOT EXISTS idx_doc_page ON knowledge_document (knowledge_base_id, del_flag, enabled, create_time, id);
CREATE INDEX IF NOT EXISTS idx_doc_sha256 ON knowledge_document (knowledge_base_id, sha256, del_flag);
CREATE INDEX IF NOT EXISTS idx_doc_process ON knowledge_document (process_status, del_flag, update_time);
CREATE INDEX IF NOT EXISTS idx_chunk_document_base ON knowledge_chunk (document_id, knowledge_base_id);
CREATE INDEX IF NOT EXISTS idx_chunk_page ON knowledge_chunk (document_id, del_flag, chunk_no, id);
CREATE INDEX IF NOT EXISTS idx_chunk_base ON knowledge_chunk (knowledge_base_id, del_flag, enabled);
CREATE INDEX IF NOT EXISTS idx_chunk_vector ON knowledge_chunk (vector_status, del_flag, update_time);
COMMENT ON COLUMN knowledge_base.id IS '应用分配的雪花ID';
COMMENT ON COLUMN knowledge_base.name IS '知识库名称';
COMMENT ON COLUMN knowledge_base.description IS '知识库说明';
COMMENT ON COLUMN knowledge_base.embedding_model_id IS '向量模型配置ID';
COMMENT ON COLUMN knowledge_base.embedding_dimension IS '向量维度，创建向量集合前确定';
COMMENT ON COLUMN knowledge_base.chunk_size IS '默认切分字符数';
COMMENT ON COLUMN knowledge_base.chunk_overlap IS '默认重叠字符数';
COMMENT ON COLUMN knowledge_base.enabled IS '自身是否启用';
COMMENT ON COLUMN knowledge_base.del_flag IS '逻辑删除：0正常，1已删除';
COMMENT ON COLUMN knowledge_base.create_time IS '创建时间';
COMMENT ON COLUMN knowledge_base.update_time IS '修改时间';
COMMENT ON COLUMN knowledge_document.id IS '应用分配的雪花ID';
COMMENT ON COLUMN knowledge_document.knowledge_base_id IS '所属知识库ID';
COMMENT ON COLUMN knowledge_document.name IS '文档展示名称';
COMMENT ON COLUMN knowledge_document.original_filename IS '上传时的原文件名';
COMMENT ON COLUMN knowledge_document.file_extension IS '不带点的小写扩展名';
COMMENT ON COLUMN knowledge_document.content_type IS '文件MIME类型';
COMMENT ON COLUMN knowledge_document.file_size IS '原文件字节数';
COMMENT ON COLUMN knowledge_document.storage_key IS '原文件存储标识';
COMMENT ON COLUMN knowledge_document.sha256 IS '原文件SHA-256';
COMMENT ON COLUMN knowledge_document.schedule_enabled IS '预留定时解析开关：0禁用，1启用';
COMMENT ON COLUMN knowledge_document.schedule_cron IS '预留定时解析cron表达式';
COMMENT ON COLUMN knowledge_document.process_status IS 'PENDING/PROCESSING/READY/FAILED';
COMMENT ON COLUMN knowledge_document.error_message IS '解析切分失败原因';
COMMENT ON COLUMN knowledge_document.chunk_size IS '本次实际切分字符数';
COMMENT ON COLUMN knowledge_document.chunk_overlap IS '本次实际重叠字符数';
COMMENT ON COLUMN knowledge_document.enabled IS '自身是否启用';
COMMENT ON COLUMN knowledge_document.del_flag IS '逻辑删除：0正常，1已删除';
COMMENT ON COLUMN knowledge_document.create_time IS '创建时间';
COMMENT ON COLUMN knowledge_document.update_time IS '修改时间';
COMMENT ON COLUMN knowledge_chunk.id IS '应用分配的雪花ID，同时用作向量库关联ID';
COMMENT ON COLUMN knowledge_chunk.knowledge_base_id IS '所属知识库ID';
COMMENT ON COLUMN knowledge_chunk.document_id IS '所属文档ID';
COMMENT ON COLUMN knowledge_chunk.chunk_no IS '文档内片段序号，从1开始';
COMMENT ON COLUMN knowledge_chunk.content IS '切片正文';
COMMENT ON COLUMN knowledge_chunk.token_count IS '估算Token数';
COMMENT ON COLUMN knowledge_chunk.content_hash IS '正文SHA-256';
COMMENT ON COLUMN knowledge_chunk.vector_status IS 'PENDING/INDEXING/READY/FAILED';
COMMENT ON COLUMN knowledge_chunk.error_message IS '向量处理失败原因';
COMMENT ON COLUMN knowledge_chunk.enabled IS '自身是否启用';
COMMENT ON COLUMN knowledge_chunk.del_flag IS '逻辑删除：0正常，1已删除';
COMMENT ON COLUMN knowledge_chunk.create_time IS '创建时间';
COMMENT ON COLUMN knowledge_chunk.update_time IS '修改时间';

-- 与原 MySQL ON UPDATE 行为保持一致，显式指定的更新时间由业务层负责。
CREATE OR REPLACE FUNCTION ragent_touch_update_time() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.update_time IS NOT DISTINCT FROM OLD.update_time THEN
        NEW.update_time = clock_timestamp();
    END IF;
    RETURN NEW;
END;
$$;
DROP TRIGGER IF EXISTS trg_knowledge_base_updated ON knowledge_base;
CREATE TRIGGER trg_knowledge_base_updated BEFORE UPDATE ON knowledge_base
FOR EACH ROW EXECUTE FUNCTION ragent_touch_update_time();
DROP TRIGGER IF EXISTS trg_knowledge_document_updated ON knowledge_document;
CREATE TRIGGER trg_knowledge_document_updated BEFORE UPDATE ON knowledge_document
FOR EACH ROW EXECUTE FUNCTION ragent_touch_update_time();
DROP TRIGGER IF EXISTS trg_knowledge_chunk_updated ON knowledge_chunk;
CREATE TRIGGER trg_knowledge_chunk_updated BEFORE UPDATE ON knowledge_chunk
FOR EACH ROW EXECUTE FUNCTION ragent_touch_update_time();
COMMIT;
