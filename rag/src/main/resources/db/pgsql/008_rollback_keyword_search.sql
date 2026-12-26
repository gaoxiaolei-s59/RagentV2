-- 先回退使用关键词检索的应用。仅清理 008 派生的索引、存储列和函数。
BEGIN;
DROP INDEX IF EXISTS idx_chunk_search_terms;
ALTER TABLE knowledge_chunk DROP COLUMN IF EXISTS search_terms;
DROP FUNCTION IF EXISTS ragent_keyword_vector(text);
DROP FUNCTION IF EXISTS ragent_keyword_terms(text);
COMMIT;
