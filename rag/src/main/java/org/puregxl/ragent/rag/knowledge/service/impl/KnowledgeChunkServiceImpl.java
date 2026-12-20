package org.puregxl.ragent.rag.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.framework.exception.ServiceException;
import org.puregxl.ragent.infra.token.TokenCounterService;
import org.puregxl.ragent.rag.knowledge.dto.request.*;
import org.puregxl.ragent.rag.knowledge.dto.response.*;
import org.puregxl.ragent.rag.knowledge.entity.*;
import org.puregxl.ragent.rag.knowledge.enums.ChunkTaskStatus;
import org.puregxl.ragent.rag.knowledge.enums.DocumentProcessStatus;
import org.puregxl.ragent.rag.knowledge.ingestion.model.*;
import org.puregxl.ragent.rag.knowledge.ingestion.pipeline.DocumentIngestionPipeline;
import org.puregxl.ragent.rag.knowledge.ingestion.splitter.SplitStrategy;
import org.puregxl.ragent.rag.knowledge.mapper.*;
import org.puregxl.ragent.rag.knowledge.service.KnowledgeChunkService;
import org.puregxl.ragent.rag.knowledge.storage.DocumentStorage;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Semaphore;

/**
 * 试切只生成临时快照，确认只提交任务。下载与解析均不占用数据库连接。
 */
@Service
@Profile("pgsql")
@RequiredArgsConstructor
public class KnowledgeChunkServiceImpl implements KnowledgeChunkService {
    private final ChunkAccess access;
    private final KnowledgeDocumentMapper documents;
    private final KnowledgeChunkMapper chunks;
    private final KnowledgeChunkTaskMapper tasks;
    private final KnowledgeChunkPreviewMapper previews;
    private final DocumentStorage storage;
    private final DocumentIngestionPipeline pipeline;
    private final TokenCounterService tokens;
    private final PlatformTransactionManager transactions;
    /**
     * 解析库需要为单个文档构造内存对象，限制每个应用实例并发解析数。
     */
    private final Semaphore slots = new Semaphore(2);

    @Value("${knowledge.chunk.preview-hours:24}")
    private int previewHours;

    @Override
    public ChunkPageResponse preview(Long kb, Long id, ChunkPreviewRequest request) {
        String owner = UserContext.getUserId();
        KnowledgeDocument doc = access.document(kb, id, false, true);
        if (!slots.tryAcquire()) {
            throw new ClientException("当前预览任务较多，请稍后重试");
        }
        try {
            SplitOptions options = SplitOptions.builder()
                    .strategy(SplitStrategy.resolve(doc.getFileExtension(), request.getStrategy()))
                    .chunkSize(request.getChunkSize() == null ? doc.getChunkSize() : request.getChunkSize())
                    .chunkOverlap(request.getChunkOverlap() == null ? doc.getChunkOverlap() : request.getChunkOverlap())
                    .cleanText(request.isCleanText()).build();
            KnowledgeChunkTask task = new KnowledgeChunkTask();
            task.setKnowledgeBaseId(kb);
            task.setDocumentId(id);
            task.setOwnerId(owner);
            task.setSourceHash(doc.getSha256());
            task.setPreviousBatchId(access.currentBatch(id));
            task.setStrategy(options.getStrategy());
            task.setChunkSize(options.getChunkSize());
            task.setChunkOverlap(options.getChunkOverlap());
            task.setCleanText(options.isCleanText());
            task.setStatus(ChunkTaskStatus.PREVIEW);

            List<KnowledgeChunkPreview> rows = parse(doc, options);
            task.setTotal(rows.size());
            task.setExpiresAt(Instant.now().plus(previewHours, ChronoUnit.HOURS));
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                KnowledgeDocument current = access.document(kb, id, true, true);
                access.checkVersion(current, task);
                if (tasks.insert(task) != 1) {
                    throw new ServiceException("预览任务保存失败");
                }
                rows.forEach(row -> row.setTaskId(task.getId()));
                previews.insert(rows, 200);
            });
            return previewPage(kb, id, task.getId(), new ChunkPageRequest());
        } finally {
            slots.release();
        }
    }

    /**
     * 比对上传时的 SHA-256，确保从 RustFS 读到的内容与用户看到的文档版本一致。
     */
    private List<KnowledgeChunkPreview> parse(KnowledgeDocument doc, SplitOptions options) {
        DocumentSource source = DocumentSource.builder().originalFilename(doc.getOriginalFilename())
                .fileExtension(doc.getFileExtension()).contentType(doc.getContentType()).build();
        try (DigestInputStream input = new DigestInputStream(storage.openStream(doc.getStorageKey()), sha256())) {
            List<DocumentChunk> result = pipeline.execute(source, input, options);
            if (!HexFormat.of().formatHex(input.getMessageDigest().digest()).equals(doc.getSha256())) {
                throw new ClientException("原文件校验失败，请重新上传");
            }
            MessageDigest digest = sha256();
            return result.stream().map(chunk -> {
                KnowledgeChunkPreview row = new KnowledgeChunkPreview();
                BeanUtils.copyProperties(chunk, row);
                row.setTokenCount(Objects.requireNonNullElse(tokens.countTokens(chunk.getContent()), 0));
                row.setContentHash(HexFormat.of().formatHex(digest.digest(chunk.getContent().getBytes(StandardCharsets.UTF_8))));
                return row;
            }).toList();
        } catch (IOException failure) {
            throw new ServiceException("读取原文件失败，请检查文件格式和存储连接");
        }
    }

    private MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ChunkPageResponse previewPage(Long kb, Long id, Long preview, ChunkPageRequest request) {
        access.document(kb, id, false, true);
        KnowledgeChunkTask task = owned(kb, id, preview);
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

    /**
     * 先锁父记录，再核对正式版本。任务表本身就是持久化队列，事务提交后才可被领取。
     */
    private ChunkTaskResponse submit(Long kb, Long id, Long taskId, boolean retry) {
        KnowledgeDocument doc = access.document(kb, id, true, true);
        KnowledgeChunkTask task = owned(kb, id, taskId);
        if (retry && task.getStatus() != ChunkTaskStatus.FAILED) {
            throw new ClientException("仅失败的任务可重试");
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
        int changed = tasks.update(null, Wrappers.<KnowledgeChunkTask>lambdaUpdate()
                .eq(KnowledgeChunkTask::getId, taskId).eq(KnowledgeChunkTask::getStatus, task.getStatus())
                .gt(KnowledgeChunkTask::getExpiresAt, Instant.now())
                .set(KnowledgeChunkTask::getStatus, ChunkTaskStatus.PENDING)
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
        task.setErrorMessage(null);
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
