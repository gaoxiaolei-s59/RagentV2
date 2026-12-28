SELECT column_name, data_type FROM information_schema.columns
WHERE table_schema = current_schema() AND table_name = 'rag_chat_turn'
  AND column_name IN ('knowledge_base_id', 'citations');
SELECT count(*) AS invalid_rows FROM rag_chat_turn
WHERE citations IS NOT NULL AND (knowledge_base_id IS NULL OR jsonb_typeof(citations) <> 'array');
