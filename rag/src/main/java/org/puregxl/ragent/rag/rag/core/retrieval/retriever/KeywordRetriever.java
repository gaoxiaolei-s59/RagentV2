package org.puregxl.ragent.rag.rag.core.retrieval.retriever;

import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.retrieval.model.KnowledgeHit;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeChunkMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.List;

/** 直接用原始问题匹配正式切片的标题和正文。 */
@Component
@Profile("pgsql")
@RequiredArgsConstructor
public class KeywordRetriever implements Retriever {
    private final KnowledgeChunkMapper chunks;

    @Override
    public List<KnowledgeHit> retrieve(RetrievalContext context) {
        RetrievalContext.checkCancelled();
        return chunks.searchByKeyword(context.getKnowledgeBaseId(), context.getModelId(),
                context.getQuery(), context.getLimit());
    }
}
