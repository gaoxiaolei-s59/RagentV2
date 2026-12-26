package org.puregxl.ragent.rag.rag.core.retrieval.retriever;

import org.puregxl.ragent.framework.retrieval.model.KnowledgeHit;

import java.util.List;

/** 单路召回策略。返回按相关性降序排列的候选，score 为该路原始分数。 */
public interface Retriever {
    List<KnowledgeHit> retrieve(RetrievalContext context);
}
