package org.puregxl.ragent.rag.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.framework.exception.ServiceException;
import org.puregxl.ragent.rag.knowledge.entity.*;
import org.puregxl.ragent.rag.knowledge.enums.ChunkMessageStatus;
import org.puregxl.ragent.rag.knowledge.enums.ChunkStage;
import org.puregxl.ragent.rag.knowledge.enums.ChunkTaskStatus;
import org.puregxl.ragent.rag.knowledge.enums.ChunkVectorStatus;
import org.puregxl.ragent.rag.knowledge.enums.DocumentProcessStatus;
import org.puregxl.ragent.rag.knowledge.mapper.*;
import org.puregxl.ragent.rag.knowledge.mq.ChunkTaskMessage;
import org.springframework.beans.BeanUtils;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;

import static org.puregxl.ragent.rag.knowledge.enums.ChunkTaskStatus.*;

/** 任务领取、正式发布和失败记录使用独立事务，进程退出后可回收超时租约。 */
@Slf4j
@Service
@Profile("pgsql")
@RequiredArgsConstructor
public class ChunkPublisher {
    private static final int PUBLISH_BATCH_SIZE = 200;
    private final KnowledgeChunkTaskMapper tasks;
    private final KnowledgeChunkPreviewMapper previews;
    private final KnowledgeChunkMapper chunks;
    private final KnowledgeDocumentMapper documents;
    private final ChunkAccess access;
    private final PlatformTransactionManager transactions;

    private final ChunkPreviewWorker previewWorker;
    private final ChunkEmbeddingWorker embeddingWorker;
    private final KnowledgeBaseMapper bases;

    /** 消息可能先于发送线程回写到达。按阶段、任务状态和代次领取，不依赖 SENT。 */
    public void run(ChunkTaskMessage message, ChunkStage stage) {
        if (message.getStage() != stage || message.getTaskId() == null || message.getAttempt() == null) {
            return;
        }
        Long taskId = message.getTaskId();
        int attempt = message.getAttempt();
        KnowledgeChunkTask task = tasks.selectById(taskId);
        if (task == null || task.getAttempt() != attempt || task.getStatus() != stage.getQueued()) {
            return;
        }
        boolean split = stage == ChunkStage.PREVIEW;
        ChunkTaskStatus active = stage.getRunning();
        if (tasks.update(null, running(task)
                .set(KnowledgeChunkTask::getStatus, active)
                .set(KnowledgeChunkTask::getProgress, split ? 10 : 5 + 90L * task.getEmbedded() / task.getTotal())
                .set(KnowledgeChunkTask::getLeaseUntil, Instant.now().plusSeconds(300))
                .set(KnowledgeChunkTask::getErrorMessage, null)
                .set(KnowledgeChunkTask::getMessageStatus, ChunkMessageStatus.SENT)
                .set(KnowledgeChunkTask::getNextRetryTime, null)
                .set(KnowledgeChunkTask::getSendToken, null)
                .set(KnowledgeChunkTask::getSendFailures, 0)
                .set(KnowledgeChunkTask::getAttempt, attempt + 1)) != 1) {
            return;
        }
        task.setStatus(active);
        task.setAttempt(attempt + 1);
        try {
            if (split) {
                previewWorker.split(task);
            } else {
                embeddingWorker.embed(task);
                new TransactionTemplate(transactions).executeWithoutResult(status -> publish(task));
            }
        } catch (RuntimeException failure) {
            log.error("切块任务失败 taskId={} status={} attempt={}", taskId, active, attempt + 1, failure);
            String errorMessage = failure instanceof ClientException client ? client.getErrorMessage()
                    : split ? "切分失败，请检查文件和存储连接后重新切分"
                    : task.getEmbedded() < task.getTotal() ? "向量化失败，请检查硅基流动密钥、额度和连接后重试"
                    : "切片入库失败，已回滚本次发布，可重试";
            fail(task, errorMessage);
        }
    }

    /** 条件更新同时校验领取代次。超时消费者不能再提交进度、失败或发布结果。 */
    static LambdaUpdateWrapper<KnowledgeChunkTask> running(KnowledgeChunkTask task) {
        return Wrappers.<KnowledgeChunkTask>lambdaUpdate().eq(KnowledgeChunkTask::getId, task.getId())
                .eq(KnowledgeChunkTask::getStatus, task.getStatus())
                .eq(KnowledgeChunkTask::getAttempt, task.getAttempt());
    }

    void fail(KnowledgeChunkTask task, String message) {
        boolean split = task.getStatus() == SPLITTING || task.getStatus() == QUEUED;
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            // 试切失败只更新个人任务，不影响文档当前已发布的版本。
            int changed = tasks.update(null, running(task)
                    .set(KnowledgeChunkTask::getStatus, split ? SPLIT_FAILED : FAILED)
                    .set(KnowledgeChunkTask::getLeaseUntil, null)
                    .set(KnowledgeChunkTask::getExpiresAt, Instant.now().plusSeconds(86400))
                    .set(KnowledgeChunkTask::getErrorMessage, message));
            if (changed == 1 && !split) {
                documents.update(null, Wrappers.<KnowledgeDocument>lambdaUpdate()
                        .eq(KnowledgeDocument::getId, task.getDocumentId())
                        .set(KnowledgeDocument::getProcessStatus, DocumentProcessStatus.FAILED)
                        .set(KnowledgeDocument::getErrorMessage, message));
            }
        });
    }

    /** 只在正式写入时锁住父库。旧切片逻辑删除、批量新增、文档参数与任务终态一同提交。 */
    private void publish(KnowledgeChunkTask task) {
        KnowledgeDocument doc = access.document(task.getKnowledgeBaseId(), task.getDocumentId(), true, true);
        access.checkVersion(doc, task);
        embeddingWorker.checkModel(task);
        // 提前条件更新以锁定本次领取版本。READY 在整个事务提交后才对其他连接可见。
        if (tasks.update(null, running(task).set(KnowledgeChunkTask::getStatus, READY)
                .set(KnowledgeChunkTask::getLeaseUntil, null).set(KnowledgeChunkTask::getProgress, 100)) != 1) {
            return;
        }
        bases.update(null, Wrappers.<KnowledgeBase>lambdaUpdate()
                .eq(KnowledgeBase::getId, task.getKnowledgeBaseId())
                .set(KnowledgeBase::getEmbeddingModelId, ChunkEmbeddingWorker.MODEL)
                .set(KnowledgeBase::getEmbeddingDimension, ChunkEmbeddingWorker.DIMENSION));
        chunks.delete(Wrappers.<KnowledgeChunk>lambdaQuery()
                .eq(KnowledgeChunk::getKnowledgeBaseId, task.getKnowledgeBaseId())
                .eq(KnowledgeChunk::getDocumentId, task.getDocumentId()));
        int count = 0;
        while (count < task.getTotal()) {
            List<KnowledgeChunkPreview> rows = previews.selectPublishBatch(task.getId(), count, PUBLISH_BATCH_SIZE);
            if (rows.isEmpty() || rows.get(rows.size() - 1).getChunkNo() != count + rows.size()) {
                throw new ServiceException("预览切片序号不连续");
            }
            List<KnowledgeChunk> batch = rows.stream().map(row -> {
                KnowledgeChunk chunk = new KnowledgeChunk();
                BeanUtils.copyProperties(row, chunk, "id");
                if (row.getEmbedding() == null) {
                    throw new ServiceException("预览切片缺少向量");
                }
                chunk.setVectorStatus(ChunkVectorStatus.READY);
                chunk.setBatchId(task.getId());
                chunk.setKnowledgeBaseId(task.getKnowledgeBaseId());
                chunk.setDocumentId(task.getDocumentId());
                return chunk;
            }).toList();
            chunks.insert(batch, PUBLISH_BATCH_SIZE);
            count += batch.size();
        }
        if (count != task.getTotal() || documents.update(null, Wrappers.<KnowledgeDocument>lambdaUpdate()
                .eq(KnowledgeDocument::getId, doc.getId())
                .set(KnowledgeDocument::getChunkSize, task.getChunkSize())
                .set(KnowledgeDocument::getChunkOverlap, task.getChunkOverlap())
                .set(KnowledgeDocument::getErrorMessage, null)
                .set(KnowledgeDocument::getProcessStatus, DocumentProcessStatus.READY)) != 1) {
            throw new ServiceException("正式切片数量或文档状态不一致");
        }
    }

    /** 未确认的任务级联删除，终态只清理快照。排队中或已领取任务保留全部正文。 */
    public void cleanup() {
        Instant now = Instant.now();
        List<KnowledgeChunkTask> expired = tasks.selectList(new Page<>(1, 100, false),
                Wrappers.<KnowledgeChunkTask>lambdaQuery()
                        .in(KnowledgeChunkTask::getStatus, PREVIEW, SPLIT_FAILED, READY, FAILED)
                        .le(KnowledgeChunkTask::getExpiresAt, now)
                        .orderByAsc(KnowledgeChunkTask::getExpiresAt));
        TransactionTemplate tx = new TransactionTemplate(transactions);
        for (KnowledgeChunkTask task : expired) {
            tx.executeWithoutResult(status -> {
                if (task.getStatus() == PREVIEW || task.getStatus() == SPLIT_FAILED) {
                    tasks.delete(Wrappers.<KnowledgeChunkTask>lambdaQuery().eq(KnowledgeChunkTask::getId, task.getId())
                            .eq(KnowledgeChunkTask::getStatus, task.getStatus()).le(KnowledgeChunkTask::getExpiresAt, now));
                } else if (tasks.update(null, Wrappers.<KnowledgeChunkTask>lambdaUpdate()
                        .eq(KnowledgeChunkTask::getId, task.getId()).in(KnowledgeChunkTask::getStatus, READY, FAILED)
                        .le(KnowledgeChunkTask::getExpiresAt, now).set(KnowledgeChunkTask::getExpiresAt, null)) == 1) {
                    previews.delete(Wrappers.<KnowledgeChunkPreview>lambdaQuery()
                            .eq(KnowledgeChunkPreview::getTaskId, task.getId()));
                }
            });
        }
    }
}
