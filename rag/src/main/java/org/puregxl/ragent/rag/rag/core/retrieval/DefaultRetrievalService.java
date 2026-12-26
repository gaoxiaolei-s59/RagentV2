package org.puregxl.ragent.rag.rag.core.retrieval;

import cn.dev33.satoken.exception.NotRoleException;
import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.framework.errorcode.BaseErrorCode;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.framework.exception.ServiceException;
import org.puregxl.ragent.framework.retrieval.RetrievalService;
import org.puregxl.ragent.framework.retrieval.model.KnowledgeHit;
import org.puregxl.ragent.framework.retrieval.model.RetrievalMode;
import org.puregxl.ragent.framework.retrieval.model.RetrievalRequest;
import org.puregxl.ragent.framework.retrieval.model.RetrievalResult;
import org.puregxl.ragent.framework.validation.ChatQuestion;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeBase;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeBaseMapper;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeChunkMapper;
import org.puregxl.ragent.rag.rag.core.retrieval.fusion.RrfFusionService;
import org.puregxl.ragent.rag.rag.core.retrieval.retriever.RetrievalContext;
import org.puregxl.ragent.rag.rag.core.retrieval.retriever.Retriever;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.puregxl.ragent.rag.rag.core.retrieval.retriever.RetrievalContext.checkCancelled;

/**
 * 统一校验身份和单库范围，再按请求模式调度召回与融合。
 */
@Service
@Profile("pgsql")
public class DefaultRetrievalService implements RetrievalService {
    private static final int DEFAULT_TOP_K = 5;
    private static final int MAX_TOP_K = 50;

    private final KnowledgeBaseMapper bases;
    private final KnowledgeChunkMapper chunks;
    private final Retriever vector;
    private final Retriever keyword;
    private final RrfFusionService fusion;
    private final TaskExecutor executor;
    private final int candidateLimit;

    public DefaultRetrievalService(KnowledgeBaseMapper bases, KnowledgeChunkMapper chunks,
                                   @Qualifier("vectorRetriever") Retriever vector,
                                   @Qualifier("keywordRetriever") Retriever keyword,
                                   RrfFusionService fusion,
                                   @Qualifier("keywordRetrievalExecutor") TaskExecutor executor,
                                   @Value("${rag.retrieval.candidate-limit:20}") int candidateLimit) {
        Assert.isTrue(candidateLimit > 0 && candidateLimit <= 500, "每路候选数必须在 1 到 500 之间");
        this.bases = bases;
        this.chunks = chunks;
        this.vector = vector;
        this.keyword = keyword;
        this.fusion = fusion;
        this.executor = executor;
        this.candidateLimit = candidateLimit;
    }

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
        RetrievalMode mode = request.getMode() == null ? RetrievalMode.VECTOR : request.getMode();
        if (mode == RetrievalMode.KEYWORD && request.getScoreThreshold() != null) {
            throw new ClientException("关键词检索不支持余弦相似度阈值");
        }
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
            if (base.getEmbeddingDimension() != RetrievalContext.DIMENSION
                    || !StringUtils.hasText(base.getEmbeddingModelId())) {
                throw new ClientException("知识库向量配置不兼容，请检查模型和维度");
            }
            int limit = mode == RetrievalMode.HYBRID ? Math.max(candidateLimit, topK) : topK;
            RetrievalContext context = new RetrievalContext(baseId, base.getEmbeddingModelId(), query, limit, threshold);
            hits = switch (mode) {
                case VECTOR -> vector.retrieve(context);
                case KEYWORD -> keyword.retrieve(context);
                case HYBRID -> hybrid(context, topK);
            };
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

    private List<KnowledgeHit> hybrid(RetrievalContext context, int topK) {
        FutureTask<List<KnowledgeHit>> keywords = new FutureTask<>(() -> keyword.retrieve(context));
        // 已有事务时复用当前连接，避免工作线程看不到事务内的变更。
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            keywords.run();
        } else {
            executor.execute(keywords);
        }
        try {
            List<KnowledgeHit> vectors = vector.retrieve(context);
            checkCancelled();
            List<KnowledgeHit> merged = fusion.fuse(vectors, keywords.get());
            checkCancelled();
            if (merged.isEmpty()) {
                return List.of();
            }
            // 向量化期间文档可能被停用或重发。先剔除已失效的切片，再截取前 K 条。
            List<Long> ids = merged.stream().map(hit -> Long.valueOf(hit.getChunkId())).toList();
            Set<Long> visible = new HashSet<>(chunks.selectVisibleIds(
                    context.getKnowledgeBaseId(), context.getModelId(), ids));
            return merged.stream().filter(hit -> visible.contains(Long.valueOf(hit.getChunkId())))
                    .limit(topK).toList();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new CancellationException("等待关键词检索时已取消");
        } catch (ExecutionException ex) {
            if (ex.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw new ServiceException("关键词检索失败", ex.getCause(), BaseErrorCode.SERVICE_ERROR);
        } finally {
            keywords.cancel(true);
        }
    }
}
