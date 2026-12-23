package org.puregxl.ragent.rag.rag.core.retrieval;

import cn.dev33.satoken.exception.NotRoleException;
import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.framework.exception.ServiceException;
import org.puregxl.ragent.framework.retrieval.RetrievalService;
import org.puregxl.ragent.framework.retrieval.model.KnowledgeHit;
import org.puregxl.ragent.framework.retrieval.model.RetrievalRequest;
import org.puregxl.ragent.framework.retrieval.model.RetrievalResult;
import org.puregxl.ragent.framework.validation.ChatQuestion;
import org.puregxl.ragent.infra.embedding.EmbeddingService;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeBase;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeBaseMapper;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeChunkMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;

/** 单库精确向量检索。远端向量化不占用数据库事务，取回的是正式切片及其来源。 */
@Service
@Profile("pgsql")
@RequiredArgsConstructor
public class DefaultRetrievalService implements RetrievalService {
    private static final int DEFAULT_TOP_K = 5;
    private static final int MAX_TOP_K = 50;
    private static final int DIMENSION = 4096;

    private final KnowledgeBaseMapper bases;
    private final EmbeddingService embeddings;
    private final KnowledgeChunkMapper chunks;

    @Override
    public RetrievalResult retrieve(RetrievalRequest request) {
        long start = System.nanoTime();
        String userId = UserContext.getUserId();
        if (!"admin".equals(UserContext.getUserContext().getRole())
                || request == null || !userId.equals(request.getUserId())) {
            throw new NotRoleException("admin");
        }
        checkCancelled();
        Long baseId = requireSingleBase(request.getKnowledgeBaseIds());
        String query = request.getQuery();
        if (!StringUtils.hasText(query) || query.length() > ChatQuestion.MAX_LENGTH) {
            throw new ClientException("检索问题不能为空且最多 " + ChatQuestion.MAX_LENGTH + " 字");
        }
        query = query.strip();
        int topK = request.getTopK() == null ? DEFAULT_TOP_K : request.getTopK();
        double threshold = request.getScoreThreshold() == null ? -1.0 : request.getScoreThreshold();
        if (topK < 1 || topK > MAX_TOP_K) {
            throw new ClientException("返回切片数量必须在 1 到 " + MAX_TOP_K + " 之间");
        }
        if (!Double.isFinite(threshold) || threshold < -1 || threshold > 1) {
            throw new ClientException("最低余弦相似度必须在 -1 到 1 之间");
        }

        KnowledgeBase base = bases.selectById(baseId);
        if (base == null || !Boolean.TRUE.equals(base.getEnabled())) {
            throw new ClientException("知识库不存在或已停用");
        }
        checkCancelled();
        List<KnowledgeHit> hits = List.of();
        // 未发布过的库允许没有模型配置，不能退回到默认模型猜测向量空间。
        if (base.getEmbeddingModelId() != null && base.getEmbeddingDimension() != null) {
            if (base.getEmbeddingDimension() != DIMENSION || !StringUtils.hasText(base.getEmbeddingModelId())) {
                throw new ClientException("知识库向量配置不兼容，请检查模型和维度");
            }
            String modelId = base.getEmbeddingModelId();
            List<Float> vector = embeddings.embed(query, modelId);
            checkCancelled();
            hits = chunks.searchByVector(baseId, modelId, queryVector(vector), topK, threshold);
            checkCancelled();
        }
        return new RetrievalResult(query, hits, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    }

    private Long requireSingleBase(List<Long> ids) {
        if (ids == null || ids.size() != 1 || ids.get(0) == null || ids.get(0) <= 0) {
            throw new ClientException("请指定一个知识库");
        }
        return ids.get(0);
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

    private void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException("知识库检索已取消");
        }
    }
}
