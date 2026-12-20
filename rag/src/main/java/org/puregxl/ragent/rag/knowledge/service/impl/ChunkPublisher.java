package org.puregxl.ragent.rag.knowledge.service.impl;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.framework.exception.ServiceException;
import org.puregxl.ragent.rag.knowledge.entity.*;
import org.puregxl.ragent.rag.knowledge.enums.ChunkTaskStatus;
import org.puregxl.ragent.rag.knowledge.enums.DocumentProcessStatus;
import org.puregxl.ragent.rag.knowledge.mapper.*;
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
    private final KnowledgeChunkTaskMapper tasks;
    private final KnowledgeChunkPreviewMapper previews;
    private final KnowledgeChunkMapper chunks;
    private final KnowledgeDocumentMapper documents;
    private final ChunkAccess access;
    private final PlatformTransactionManager transactions;

    /** 每次只读候选 ID，多个节点拿到相同 ID 时由 run 内的条件更新决定最终执行者。 */
    public List<Long> pending() {
        return tasks.selectList(new Page<>(1, 8, false), Wrappers.<KnowledgeChunkTask>lambdaQuery()
                .select(KnowledgeChunkTask::getId)
                .and(q -> q.eq(KnowledgeChunkTask::getStatus, PENDING)
                        .or(expired -> expired.eq(KnowledgeChunkTask::getStatus, PROCESSING)
                                .lt(KnowledgeChunkTask::getLeaseUntil, Instant.now())))
                .orderByAsc(KnowledgeChunkTask::getCreateTime)).stream().map(KnowledgeChunkTask::getId).toList();
    }

    /** 领取任务时同时比较状态和尝试次数，防止旧轮询结果重新领取已经换代的任务。 */
    public void run(Long taskId) {
        KnowledgeChunkTask task = tasks.selectById(taskId);
        if (task == null || (task.getStatus() != PENDING && task.getStatus() != PROCESSING)) {
            return;
        }
        LambdaUpdateWrapper<KnowledgeChunkTask> claim = Wrappers.<KnowledgeChunkTask>lambdaUpdate()
                .eq(KnowledgeChunkTask::getId, taskId)
                .eq(KnowledgeChunkTask::getStatus, task.getStatus())
                .eq(KnowledgeChunkTask::getAttempt, task.getAttempt());
        if (task.getStatus() == PROCESSING) {
            claim.lt(KnowledgeChunkTask::getLeaseUntil, Instant.now());
        }
        task.setAttempt(task.getAttempt() + 1);
        if (tasks.update(null, claim.set(KnowledgeChunkTask::getStatus, PROCESSING)
                .set(KnowledgeChunkTask::getLeaseUntil, Instant.now().plusSeconds(300))
                .set(KnowledgeChunkTask::getAttempt, task.getAttempt())) != 1) {
            return;
        }

        TransactionTemplate tx = new TransactionTemplate(transactions);
        try {
            tx.executeWithoutResult(status -> publish(task));
        } catch (RuntimeException failure) {
            log.error("切片发布失败 taskId={} attempt={}", taskId, task.getAttempt(), failure);
            String message = failure instanceof ClientException client
                    ? client.getErrorMessage() : "切片入库失败，已回滚本次发布，可重试";
            tx.executeWithoutResult(status -> {
                if (finish(task, FAILED, message)) {
                    documents.update(null, Wrappers.<KnowledgeDocument>lambdaUpdate()
                            .eq(KnowledgeDocument::getId, task.getDocumentId())
                            .set(KnowledgeDocument::getProcessStatus, DocumentProcessStatus.FAILED)
                            .set(KnowledgeDocument::getErrorMessage, message));
                }
            });
        }
    }

    /** 只在正式写入时锁住父库。旧切片逻辑删除、批量新增、文档参数与任务终态一同提交。 */
    private void publish(KnowledgeChunkTask task) {
        KnowledgeDocument doc = access.document(task.getKnowledgeBaseId(), task.getDocumentId(), true, true);
        access.checkVersion(doc, task);
        // 提前条件更新以锁定本次领取版本。READY 在整个事务提交后才对其他连接可见。
        if (!finish(task, READY, null)) {
            return;
        }
        chunks.delete(Wrappers.<KnowledgeChunk>lambdaQuery()
                .eq(KnowledgeChunk::getKnowledgeBaseId, task.getKnowledgeBaseId())
                .eq(KnowledgeChunk::getDocumentId, task.getDocumentId()));
        int count = 0;
        while (count < task.getTotal()) {
            List<KnowledgeChunkPreview> rows = previews.selectList(new Page<>(1, 200, false),
                    Wrappers.<KnowledgeChunkPreview>lambdaQuery()
                            .eq(KnowledgeChunkPreview::getTaskId, task.getId())
                            .gt(KnowledgeChunkPreview::getChunkNo, count)
                            .orderByAsc(KnowledgeChunkPreview::getChunkNo));
            if (rows.isEmpty() || rows.get(rows.size() - 1).getChunkNo() != count + rows.size()) {
                throw new ServiceException("预览切片序号不连续");
            }
            List<KnowledgeChunk> batch = rows.stream().map(row -> {
                KnowledgeChunk chunk = new KnowledgeChunk();
                BeanUtils.copyProperties(row, chunk, "id");
                chunk.setBatchId(task.getId());
                chunk.setKnowledgeBaseId(task.getKnowledgeBaseId());
                chunk.setDocumentId(task.getDocumentId());
                return chunk;
            }).toList();
            chunks.insert(batch, 200);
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

    private boolean finish(KnowledgeChunkTask task, ChunkTaskStatus status, String message) {
        return tasks.update(null, Wrappers.<KnowledgeChunkTask>lambdaUpdate()
                .eq(KnowledgeChunkTask::getId, task.getId()).eq(KnowledgeChunkTask::getStatus, PROCESSING)
                .eq(KnowledgeChunkTask::getAttempt, task.getAttempt()).set(KnowledgeChunkTask::getStatus, status)
                .set(KnowledgeChunkTask::getLeaseUntil, null).set(KnowledgeChunkTask::getErrorMessage, message)) == 1;
    }

    /** 未确认的任务级联删除，终态只清理快照。排队中或已领取任务保留全部正文。 */
    public void cleanup() {
        Instant now = Instant.now();
        List<KnowledgeChunkTask> expired = tasks.selectList(new Page<>(1, 100, false),
                Wrappers.<KnowledgeChunkTask>lambdaQuery()
                        .in(KnowledgeChunkTask::getStatus, PREVIEW, READY, FAILED)
                        .le(KnowledgeChunkTask::getExpiresAt, now)
                        .orderByAsc(KnowledgeChunkTask::getExpiresAt));
        TransactionTemplate tx = new TransactionTemplate(transactions);
        for (KnowledgeChunkTask task : expired) {
            tx.executeWithoutResult(status -> {
                if (task.getStatus() == PREVIEW) {
                    tasks.delete(Wrappers.<KnowledgeChunkTask>lambdaQuery().eq(KnowledgeChunkTask::getId, task.getId())
                            .eq(KnowledgeChunkTask::getStatus, PREVIEW).le(KnowledgeChunkTask::getExpiresAt, now));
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
