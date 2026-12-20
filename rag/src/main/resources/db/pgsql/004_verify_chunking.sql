-- 预期返回两个表名和五个正式切片字段。最后两项检查均应为空。
SELECT table_name FROM information_schema.tables WHERE table_schema = current_schema()
 AND table_name IN ('knowledge_chunk_task', 'knowledge_chunk_preview');
SELECT column_name FROM information_schema.columns WHERE table_schema = current_schema()
 AND table_name = 'knowledge_chunk' AND column_name IN ('batch_id','start_page','end_page','heading','metadata');
SELECT document_id FROM knowledge_chunk_task WHERE status IN ('PENDING','PROCESSING')
 GROUP BY document_id HAVING count(*) > 1;
SELECT t.id FROM knowledge_chunk_task t LEFT JOIN knowledge_chunk_preview p ON p.task_id = t.id
 WHERE t.status IN ('PREVIEW','PENDING','PROCESSING') GROUP BY t.id HAVING count(p.id) <> t.total;
