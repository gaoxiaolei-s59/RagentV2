-- 在目标 schema 验证既有行回填和编号边界，不读取正文内容。
SELECT attgenerated = 's' AS stored_search_terms
FROM pg_attribute WHERE attrelid = 'knowledge_chunk'::regclass AND attname = 'search_terms';
SELECT indisvalid AS gin_ready FROM pg_index WHERE indexrelid = 'idx_chunk_search_terms'::regclass;
SELECT count(*) FILTER (WHERE search_terms IS NULL) AS missing_search_terms FROM knowledge_chunk;
WITH sample AS (SELECT ragent_keyword_vector('讨论室每间可容纳六人。HJ-07 ERR_10086') AS terms)
SELECT terms @@ '''讨论'' & ''论室'''::tsquery AS chinese,
       terms @@ '''hj-07'' & ''err_10086'''::tsquery AS identifiers,
       NOT (terms @@ '''hj-070'' | ''10086'''::tsquery) AS exact_only
FROM sample;
