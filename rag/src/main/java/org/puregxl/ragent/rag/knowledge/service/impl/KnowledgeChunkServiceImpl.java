package org.puregxl.ragent.rag.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.framework.exception.ServiceException;
import org.puregxl.ragent.rag.knowledge.dto.request.*;
import org.puregxl.ragent.rag.knowledge.dto.response.*;
import org.puregxl.ragent.rag.knowledge.entity.*;
import org.puregxl.ragent.rag.knowledge.enums.ChunkMessageStatus;
import org.puregxl.ragent.rag.knowledge.enums.ChunkStage;
import org.puregxl.ragent.rag.knowledge.enums.ChunkTaskStatus;
import org.puregxl.ragent.rag.knowledge.enums.DocumentProcessStatus;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.SplitStrategy;
import org.puregxl.ragent.rag.knowledge.mapper.*;
import org.puregxl.ragent.rag.knowledge.mq.ChunkTaskMessage;
import org.puregxl.ragent.rag.knowledge.service.KnowledgeChunkService;
import org.springframework.beans.BeanUtils;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;

/**
 * 试切只生成临时快照，确认只提交任务。下载与解析均不占用数据库连接。
 */
@Service
@Profile("pgsql")
@RequiredArgsConstructor
public class KnowledgeChunkServiceImpl implements KnowledgeChunkService {
    private final ChunkAccess access;
    private final ApplicationEventPublisher events;
    private final KnowledgeDocumentMapper documents;
    private final KnowledgeChunkMapper chunks;
    private final KnowledgeChunkTaskMapper tasks;
    private final KnowledgeChunkPreviewMapper previews;

    /**
     * 同一个用户对同一个文档的相同并发请求复用任务，事务内不访问 RustFS 或消息队列。
     */
    @Override
    @Transactional
    public ChunkTaskResponse preview(Long kb, Long id, ChunkPreviewRequest request) {
        String owner = UserContext.getUserId();
        KnowledgeDocument doc = access.document(kb, id, true, true);
        SplitStrategy strategy = SplitStrategy.resolve(doc.getFileExtension(), request.getStrategy());
        int size = request.getChunkSize() == null ? doc.getChunkSize() : request.getChunkSize();
        int overlap = request.getChunkOverlap() == null ? doc.getChunkOverlap() : request.getChunkOverlap();
        if (size < 1 || size > 100_000 || overlap < 0 || overlap >= size) {
            throw new ClientException("切片长度须为 1 到 100000，重叠须非负且小于切片长度");
        }

        // 相同参数复用正在执行的任务，不重复提交投递事件。
        KnowledgeChunkTask active = tasks.selectOne(Wrappers.<KnowledgeChunkTask>lambdaQuery()
                .eq(KnowledgeChunkTask::getDocumentId, id).eq(KnowledgeChunkTask::getOwnerId, owner)
                .in(KnowledgeChunkTask::getStatus, ChunkTaskStatus.QUEUED, ChunkTaskStatus.SPLITTING));

        if (active != null) {
            if (active.getStrategy() == strategy && active.getChunkSize() == size
                    && active.getChunkOverlap() == overlap && active.getCleanText() == request.isCleanText()) {
                return response(active);
            }
            throw new ClientException("当前文档正在切分，请完成后再修改参数");
        }
        KnowledgeChunkTask task = new KnowledgeChunkTask();
        task.setKnowledgeBaseId(kb);
        task.setDocumentId(id);
        task.setOwnerId(owner);
        task.setSourceHash(doc.getSha256());
        task.setPreviousBatchId(access.currentBatch(id));
        task.setStrategy(strategy);
        task.setChunkSize(size);
        task.setChunkOverlap(overlap);
        task.setCleanText(request.isCleanText());
        task.setStatus(ChunkTaskStatus.QUEUED);
        task.setMessageStatus(ChunkMessageStatus.PENDING);
        task.setNextRetryTime(Instant.now());
        task.setTotal(0);
        if (tasks.insert(task) != 1) {
            throw new ServiceException("切分任务保存失败");
        }
        events.publishEvent(new ChunkTaskMessage(task.getId(), ChunkStage.PREVIEW, task.getAttempt()));
        return response(task);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ChunkPageResponse previewPage(Long kb, Long id, Long preview, ChunkPageRequest request) {
        access.document(kb, id, false, true);
        KnowledgeChunkTask task = owned(kb, id, preview);
        if (task.getStatus() != ChunkTaskStatus.PREVIEW) {
            throw new ClientException("当前任务没有待确认的预览");
        }
        requireFresh(task);
        Page<KnowledgeChunkPreview> page = previews.selectPage(new Page<>(request.getPageNum(), request.getPageSize()),
                Wrappers.<KnowledgeChunkPreview>lambdaQuery().eq(KnowledgeChunkPreview::getTaskId, preview)
                        .orderByAsc(KnowledgeChunkPreview::getChunkNo));
        return ChunkPageResponse.builder().previewId(preview.toString()).expiresAt(task.getExpiresAt())
                .strategy(task.getStrategy()).chunkSize(task.getChunkSize()).chunkOverlap(task.getChunkOverlap())
                .cleanText(task.getCleanText()).pageNum(page.getCurrent()).pageSize(page.getSize()).total(page.getTotal())
                .records(page.getRecords().stream().map(row -> {
                    ChunkResponse response = new ChunkResponse();
                    BeanUtils.copyProperties(row, response);
                    response.setId(row.getId().toString());
                    return response;
                }).toList()).build();
    }

    @Override
    @Transactional
    public ChunkTaskResponse confirm(Long kb, Long id, Long preview) {
        return submit(kb, id, preview, false);
    }

    @Override
    @Transactional
    public ChunkTaskResponse retry(Long kb, Long id, Long taskId) {
        return submit(kb, id, taskId, true);
    }

    /** 锁住父记录后校验版本，投递状态、任务和文档在同一事务内提交。 */
    private ChunkTaskResponse submit(Long kb, Long id, Long taskId, boolean retry) {
        KnowledgeDocument doc = access.document(kb, id, true, true);
        KnowledgeChunkTask task = owned(kb, id, taskId);
        if (retry && task.getStatus() != ChunkTaskStatus.FAILED) {
            throw new ClientException("仅入库失败的任务可重试");
        }
        if (task.getTotal() == 0) {
            throw new ClientException("请等待切分成功后再确认入库");
        }
        if (!retry && task.getStatus() != ChunkTaskStatus.PREVIEW) {
            return response(task);
        }
        requireFresh(task);
        access.checkVersion(doc, task);
        if (tasks.exists(Wrappers.<KnowledgeChunkTask>lambdaQuery()
                .eq(KnowledgeChunkTask::getDocumentId, id)
                .in(KnowledgeChunkTask::getStatus, ChunkTaskStatus.PENDING, ChunkTaskStatus.PROCESSING))) {
            throw new ClientException("当前文档已有发布任务，请等待完成");
        }
        // 发送耗尽时旧消息可能仍在路上，手动重试前使未被消费的旧代次失效。
        int attempt = task.getAttempt() + (task.getMessageStatus() == ChunkMessageStatus.FAILED ? 1 : 0);
        int changed = tasks.update(null, Wrappers.<KnowledgeChunkTask>lambdaUpdate()
                .eq(KnowledgeChunkTask::getId, taskId).eq(KnowledgeChunkTask::getStatus, task.getStatus())
                .gt(KnowledgeChunkTask::getExpiresAt, Instant.now())
                .set(KnowledgeChunkTask::getStatus, ChunkTaskStatus.PENDING)
                .set(KnowledgeChunkTask::getSendFailures, 0)
                .set(KnowledgeChunkTask::getAttempt, attempt)
                .set(KnowledgeChunkTask::getMessageStatus, ChunkMessageStatus.PENDING)
                .set(KnowledgeChunkTask::getNextRetryTime, Instant.now())
                .set(KnowledgeChunkTask::getSendToken, null)
                .set(KnowledgeChunkTask::getLeaseUntil, null)
                .set(KnowledgeChunkTask::getProgress, 0)
                .set(KnowledgeChunkTask::getErrorMessage, null));

        if (changed != 1) {
            throw new ClientException("预览已失效，请重新预览");
        }
        if (documents.update(null, Wrappers.<KnowledgeDocument>lambdaUpdate().eq(KnowledgeDocument::getId, id)
                .set(KnowledgeDocument::getProcessStatus, DocumentProcessStatus.PROCESSING)
                .set(KnowledgeDocument::getErrorMessage, null)) != 1) {
            throw new ServiceException("文档状态更新失败");
        }
        task.setStatus(ChunkTaskStatus.PENDING);
        task.setProgress(0);
        task.setErrorMessage(null);
        task.setAttempt(attempt);
        events.publishEvent(new ChunkTaskMessage(taskId, ChunkStage.EMBEDDING, attempt));
        return response(task);
    }

    private void requireFresh(KnowledgeChunkTask task) {
        if (task.getExpiresAt() == null || !task.getExpiresAt().isAfter(Instant.now())) {
            throw new ClientException("预览已过期，请重新预览");
        }
    }

    private KnowledgeChunkTask owned(Long kb, Long id, Long taskId) {
        KnowledgeChunkTask task = tasks.selectById(taskId);
        if (task == null || !kb.equals(task.getKnowledgeBaseId()) || !id.equals(task.getDocumentId())
                || !UserContext.getUserId().equals(task.getOwnerId())) {
            throw new ClientException("预览或任务不存在");
        }
        return task;
    }

    @Override
    public ChunkTaskResponse task(Long kb, Long id, Long taskId) {
        access.document(kb, id, false, false);
        return response(owned(kb, id, taskId));
    }

    private ChunkTaskResponse response(KnowledgeChunkTask task) {
        return ChunkTaskResponse.builder().taskId(task.getId().toString()).status(task.getStatus())
                .embedded(task.getEmbedded())
                .progress(task.getStatus() == ChunkTaskStatus.READY || task.getStatus() == ChunkTaskStatus.PREVIEW
                        ? 100 : task.getProgress())
                .attempt(task.getAttempt()).total(task.getTotal()).errorMessage(task.getErrorMessage())
                .published(task.getStatus() == ChunkTaskStatus.READY ? task.getTotal() : 0).build();
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ChunkPageResponse page(Long kb, Long id, ChunkPageRequest request) {
        access.document(kb, id, false, false);
        Page<KnowledgeChunk> page = chunks.selectPage(new Page<>(request.getPageNum(), request.getPageSize()),
                Wrappers.<KnowledgeChunk>lambdaQuery().eq(KnowledgeChunk::getKnowledgeBaseId, kb)
                        .eq(KnowledgeChunk::getDocumentId, id).orderByAsc(KnowledgeChunk::getChunkNo, KnowledgeChunk::getId));
        return ChunkPageResponse.builder().pageNum(page.getCurrent()).pageSize(page.getSize()).total(page.getTotal())
                .records(page.getRecords().stream().map(this::chunk).toList()).build();
    }

    @Override
    public ChunkResponse detail(Long kb, Long id, Long chunkId) {
        access.document(kb, id, false, false);
        KnowledgeChunk row = chunks.selectById(chunkId);
        if (row == null || !id.equals(row.getDocumentId()) || !kb.equals(row.getKnowledgeBaseId())) {
            throw new ClientException("切片不存在或不属于当前文档");
        }
        return chunk(row);
    }

    private ChunkResponse chunk(KnowledgeChunk row) {
        ChunkResponse result = new ChunkResponse();
        BeanUtils.copyProperties(row, result);
        result.setId(row.getId().toString());
        result.setBatchId(Objects.toString(row.getBatchId(), null));
        return result;
    }
}
