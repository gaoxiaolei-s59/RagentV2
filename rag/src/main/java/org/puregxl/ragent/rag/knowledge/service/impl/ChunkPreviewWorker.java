package org.puregxl.ragent.rag.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.framework.exception.ServiceException;
import org.puregxl.ragent.infra.token.TokenCounterService;
import org.puregxl.ragent.rag.knowledge.entity.*;
import org.puregxl.ragent.rag.knowledge.enums.ChunkTaskStatus;
import org.puregxl.ragent.rag.knowledge.ingestion.model.*;
import org.puregxl.ragent.rag.knowledge.ingestion.pipeline.DocumentIngestionPipeline;
import org.puregxl.ragent.rag.knowledge.mapper.*;
import org.puregxl.ragent.rag.knowledge.storage.DocumentStorage;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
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

/**
 * 消费线程从任务恢复所有参数，下载和解析期间不占用事务或依赖请求线程的用户信息。
 */
@Service
@Profile("pgsql")
@RequiredArgsConstructor
public class ChunkPreviewWorker {
    private final ChunkAccess access;
    private final KnowledgeChunkTaskMapper tasks;
    private final KnowledgeChunkPreviewMapper previews;
    private final DocumentStorage storage;
    private final DocumentIngestionPipeline pipeline;
    private final TokenCounterService tokens;
    private final PlatformTransactionManager transactions;

    @Value("${knowledge.chunk.preview-hours:24}")
    private int previewHours;

    void split(KnowledgeChunkTask task) {
        KnowledgeDocument doc = access.document(task.getKnowledgeBaseId(), task.getDocumentId(), false, true);
        access.checkVersion(doc, task);
        SplitOptions options = SplitOptions.builder().strategy(task.getStrategy()).chunkSize(task.getChunkSize())
                .chunkOverlap(task.getChunkOverlap()).cleanText(task.getCleanText()).build();
        List<KnowledgeChunkPreview> rows = parse(doc, options, task);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            KnowledgeDocument current = access.document(task.getKnowledgeBaseId(), task.getDocumentId(), true, true);
            access.checkVersion(current, task);
            // 只有本次租约仍有效的消费者才能原子发布预览和第一版计数。
            if (tasks.update(null, ChunkPublisher.running(task)
                    .set(KnowledgeChunkTask::getStatus, ChunkTaskStatus.PREVIEW)
                    .set(KnowledgeChunkTask::getProgress, 100)
                    .set(KnowledgeChunkTask::getLeaseUntil, null)
                    .set(KnowledgeChunkTask::getTotal, rows.size())
                    .set(KnowledgeChunkTask::getExpiresAt, Instant.now().plus(previewHours, ChronoUnit.HOURS))) == 1) {
                previews.insert(rows, 200);
            }
        });
    }

    /**
     * 比对上传时的 SHA-256，确保从 RustFS 读到的内容与用户看到的文档版本一致。
     */
    private List<KnowledgeChunkPreview> parse(KnowledgeDocument doc, SplitOptions options, KnowledgeChunkTask task) {
        DocumentSource source = DocumentSource.builder().originalFilename(doc.getOriginalFilename())
                .fileExtension(doc.getFileExtension()).contentType(doc.getContentType()).build();
        try (DigestInputStream input = new DigestInputStream(storage.openStream(doc.getStorageKey()), sha256())) {
            List<DocumentChunk> result = pipeline.execute(source, input, options);
            if (!HexFormat.of().formatHex(input.getMessageDigest().digest()).equals(doc.getSha256())) {
                throw new ClientException("原文件校验失败，请重新上传");
            }
            if (tasks.update(null, ChunkPublisher.running(task)
                    .set(KnowledgeChunkTask::getProgress, 75)
                    .set(KnowledgeChunkTask::getLeaseUntil, Instant.now().plusSeconds(300))) != 1) {
                throw new ClientException("切分任务已被重新领取");
            }
            MessageDigest digest = sha256();
            return result.stream().map(chunk -> {
                KnowledgeChunkPreview row = new KnowledgeChunkPreview();
                BeanUtils.copyProperties(chunk, row);
                row.setTaskId(task.getId());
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

}
