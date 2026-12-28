-- 回退应用并备份历史引用后再执行，删除引用映射会使既有回答中的编号无法打开。
BEGIN;
ALTER TABLE rag_chat_turn DROP COLUMN IF EXISTS citations, DROP COLUMN IF EXISTS knowledge_base_id;
COMMIT;
