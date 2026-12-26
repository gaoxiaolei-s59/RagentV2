package org.puregxl.ragent.framework.retrieval.model;

/** 一次检索采用的召回方式。 */
public enum RetrievalMode {
    /** 按问题与切片的余弦相似度召回，兼容未指定模式的请求。 */
    VECTOR,
    /** 只使用 PostgreSQL 全文检索，不调用向量模型。 */
    KEYWORD,
    /** 分别召回两组候选，按各自排名做 RRF 融合。 */
    HYBRID
}
