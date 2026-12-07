SELECT current_database(), current_user;
SELECT extname, extversion FROM pg_extension WHERE extname = 'vector';
SELECT table_name, column_name, data_type, is_nullable, column_default
FROM information_schema.columns
WHERE table_schema='public' AND table_name IN ('knowledge_base','knowledge_document','knowledge_chunk','t_user')
ORDER BY table_name, ordinal_position;
SELECT tablename,indexname,indexdef FROM pg_indexes
WHERE schemaname='public' AND tablename IN ('knowledge_base','knowledge_document','knowledge_chunk','t_user');
-- 用临时向量验证余弦距离运算，0 表示完全同向。不创建永久向量表。
SELECT '[1,0,0]'::vector <=> '[1,0,0]'::vector AS cosine_distance;
