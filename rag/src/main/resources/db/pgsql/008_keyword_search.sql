-- 在 005 之后执行。首次生成存储列会回填历史切片并锁表，生产环境请安排维护窗口。
BEGIN;

-- 查询与切片共享分词规则。中文按连续汉字生成相邻双字，英文、数字和业务编号保留整词。
-- 只输出受限字符集内的词元，查询侧仍需 quote_literal，避免解释用户提供的 tsquery 操作符。
CREATE OR REPLACE FUNCTION ragent_keyword_terms(input_text text)
RETURNS SETOF text LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE AS $$
    WITH parts AS (
        SELECT m[1] AS han, m[2] AS word
        FROM regexp_matches(lower(input_text COLLATE "C"),
            '([㐀-䶿一-鿿]+)|([a-z0-9]+(?:[-_][a-z0-9]+)*)', 'g') AS m
    )
    SELECT word FROM parts WHERE length(word) <= 500
    UNION ALL
    SELECT pair
    FROM parts
    CROSS JOIN LATERAL (
        SELECT ch || lead(ch) OVER (ORDER BY pos) AS pair
        FROM string_to_table(han, NULL) WITH ORDINALITY AS chars(ch, pos)
    ) AS pairs
    WHERE pair IS NOT NULL
    UNION ALL
    SELECT han FROM parts WHERE length(han) = 1
$$;

-- array_to_tsvector 直接保留词元，避免 simple 配置再次拆分 HJ-07、ERR_10086。
CREATE OR REPLACE FUNCTION ragent_keyword_vector(input_text text)
RETURNS tsvector LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
RETURN array_to_tsvector(ARRAY(SELECT ragent_keyword_terms(input_text)));

ALTER TABLE knowledge_chunk ADD COLUMN IF NOT EXISTS search_terms tsvector
    GENERATED ALWAYS AS (ragent_keyword_vector(coalesce(heading, '') || ' ' || content)) STORED;
COMMENT ON COLUMN knowledge_chunk.search_terms IS '标题和正文的检索词元，随正式切片自动生成';
CREATE INDEX IF NOT EXISTS idx_chunk_search_terms ON knowledge_chunk USING gin(search_terms)
    WHERE enabled AND del_flag = 0 AND vector_status = 'READY' AND embedding IS NOT NULL;
COMMIT;
