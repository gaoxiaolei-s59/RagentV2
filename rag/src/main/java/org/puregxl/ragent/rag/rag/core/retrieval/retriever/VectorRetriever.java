package org.puregxl.ragent.rag.rag.core.retrieval.retriever;

import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.exception.ServiceException;
import org.puregxl.ragent.framework.retrieval.model.KnowledgeHit;
import org.puregxl.ragent.infra.embedding.EmbeddingService;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeChunkMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.List;

import static org.puregxl.ragent.rag.rag.core.retrieval.retriever.RetrievalContext.DIMENSION;

/** 在知识库发布时确定的向量空间内，按余弦相似度召回切片。 */
@Component
@Profile("pgsql")
@RequiredArgsConstructor
public class VectorRetriever implements Retriever {
    private final EmbeddingService embeddings;
    private final KnowledgeChunkMapper chunks;

    @Override
    public List<KnowledgeHit> retrieve(RetrievalContext context) {
        RetrievalContext.checkCancelled();
        List<Float> vector = embeddings.embed(context.getQuery(), context.getModelId());
        RetrievalContext.checkCancelled();
        return chunks.searchByVector(context.getKnowledgeBaseId(), context.getModelId(), queryVector(vector),
                context.getLimit(), context.getScoreThreshold());
    }

    /** 零向量没有可用的余弦相似度，明确报告模型响应错误。 */
    private float[] queryVector(List<Float> vector) {
        if (vector == null || vector.size() != DIMENSION) {
            throw new ServiceException("查询向量维度不符合知识库要求");
        }
        float[] values = new float[DIMENSION];
        boolean nonZero = false;
        for (int i = 0; i < DIMENSION; i++) {
            Float value = vector.get(i);
            if (value == null || !Float.isFinite(value)) {
                throw new ServiceException("查询向量包含无效数值");
            }
            values[i] = value;
            nonZero |= value != 0f;
        }
        if (!nonZero) {
            throw new ServiceException("查询向量不能为零向量");
        }
        return values;
    }
}
