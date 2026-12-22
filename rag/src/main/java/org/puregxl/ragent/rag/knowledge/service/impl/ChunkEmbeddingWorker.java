package org.puregxl.ragent.rag.knowledge.service.impl;

import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.infra.embedding.EmbeddingService;
import org.puregxl.ragent.rag.knowledge.entity.*;
import org.puregxl.ragent.rag.knowledge.mapper.*;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * 确认后按序向量化文本。远端调用不持有事务，每批向量与进度一起提交，可断点重试。
 */
@Service
@Profile("pgsql")
@RequiredArgsConstructor
public class ChunkEmbeddingWorker {
    static final String MODEL = "qwen3-vl-embedding-8b";
    static final int DIMENSION = 4096;
    private static final int BATCH_SIZE = 16;
    private final EmbeddingService embeddings;
    private final KnowledgeChunkPreviewMapper previews;
    private final KnowledgeChunkTaskMapper tasks;
    private final KnowledgeBaseMapper bases;
    private final ChunkAccess access;
    private final PlatformTransactionManager transactions;

    void embed(KnowledgeChunkTask task) {
        KnowledgeDocument doc = access.document(task.getKnowledgeBaseId(), task.getDocumentId(), false, true);
        access.checkVersion(doc, task);
        checkModel(task);
        while (task.getEmbedded() < task.getTotal()) {
            int start = task.getEmbedded();
            List<KnowledgeChunkPreview> rows = previews.selectEmbeddingBatch(task.getId(), start, BATCH_SIZE);
            int end = start + rows.size();
            if (rows.isEmpty() || end > task.getTotal() || rows.get(rows.size() - 1).getChunkNo() != end) {
                throw new ClientException("预览快照不完整，请重新切分");
            }
            List<List<Float>> vectors = embeddings.embedBatch(
                    rows.stream().map(KnowledgeChunkPreview::getContent).toList(), MODEL);
            if (vectors.size() != rows.size()) {
                throw new ClientException("模型返回的向量数量与切片数量不一致");
            }
            List<KnowledgeChunkPreview> updates = new ArrayList<>(rows.size());
            for (int i = 0; i < rows.size(); i++) {
                KnowledgeChunkPreview update = new KnowledgeChunkPreview();
                update.setId(rows.get(i).getId());
                update.setEmbedding(validate(vectors.get(i)));
                updates.add(update);
            }
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                if (tasks.update(null, ChunkPublisher.running(task).eq(KnowledgeChunkTask::getEmbedded, start)
                        .set(KnowledgeChunkTask::getEmbedded, end)
                        .set(KnowledgeChunkTask::getProgress, 5 + 90L * end / task.getTotal())
                        .set(KnowledgeChunkTask::getLeaseUntil, Instant.now().plusSeconds(300))) != 1) {
                    throw new ClientException("向量化任务已被重新领取");
                }
                previews.updateById(updates, BATCH_SIZE);
            });
            task.setEmbedded(end);
        }
    }

    /**
     * 首次调用前和发布锁内各校验一次，避免用户更新配置后被旧任务覆盖。
     */
    void checkModel(KnowledgeChunkTask task) {
        KnowledgeBase base = bases.selectById(task.getKnowledgeBaseId());
        if (base == null || (base.getEmbeddingModelId() != null && !MODEL.equals(base.getEmbeddingModelId()))
                || (base.getEmbeddingDimension() != null && base.getEmbeddingDimension() != DIMENSION)) {
            throw new ClientException("知识库向量配置与 Qwen3-VL-Embedding-8B 的 4096 维向量不兼容");
        }
    }

    private float[] validate(List<Float> vector) {
        if (vector == null || vector.size() != DIMENSION) {
            throw new ClientException("模型返回的向量维度不符合 4096 维要求");
        }
        float[] values = new float[DIMENSION];
        for (int i = 0; i < DIMENSION; i++) {
            Float value = vector.get(i);
            if (value == null || !Float.isFinite(value)) {
                throw new ClientException("模型返回的向量包含无效数值");
            }
            values[i] = value;
        }
        return values;
    }
}
