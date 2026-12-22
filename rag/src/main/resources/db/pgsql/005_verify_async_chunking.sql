SELECT table_name, attname, format_type(a.atttypid,a.atttypmod)
FROM (VALUES ('knowledge_chunk_task'),('knowledge_chunk_preview'),('knowledge_chunk')) AS t(table_name)
JOIN pg_attribute a ON a.attrelid = t.table_name::regclass
WHERE attname IN ('progress','embedded','send_failures','embedding') AND NOT attisdropped;
-- 以下应为空。历史 PENDING 切片可在重新切分并确认后补齐。
SELECT id FROM knowledge_chunk WHERE vector_status='READY' AND del_flag=0 AND embedding IS NULL;
SELECT id FROM knowledge_chunk_task WHERE embedded > total OR progress NOT BETWEEN 0 AND 100;
