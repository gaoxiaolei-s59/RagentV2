package org.puregxl.ragent.rag.knowledge.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.rag.knowledge.entity.*;
import org.puregxl.ragent.rag.knowledge.mapper.*;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/** 对文件、预览和发布共用的归属检查。写操作先锁父库，与文档改名、停用和删除顺序一致。 */
@Component
@Profile("pgsql")
@RequiredArgsConstructor
public class ChunkAccess {
    private final KnowledgeBaseMapper bases;
    private final KnowledgeDocumentMapper documents;
    private final KnowledgeChunkMapper chunks;

    KnowledgeDocument document(Long kb, Long id, boolean lock, boolean requireEnabled) {
        KnowledgeBase base = lock ? bases.selectActiveForUpdate(kb) : bases.selectById(kb);
        if (base == null || !Integer.valueOf(0).equals(base.getDelFlag())) {
            throw new ClientException("知识库不存在或已删除");
        }
        KnowledgeDocument doc = documents.selectById(id);
        if (doc == null || !kb.equals(doc.getKnowledgeBaseId())) {
            throw new ClientException("文档不存在或不属于当前知识库");
        }
        if (requireEnabled && (!Boolean.TRUE.equals(base.getEnabled()) || !Boolean.TRUE.equals(doc.getEnabled()))) {
            throw new ClientException("知识库或文档已禁用");
        }
        return doc;
    }

    /** 所有当前有效的切片属于同一个发布批次。首次发布或历史无批次记录时返回 null。 */
    Long currentBatch(Long doc) {
        List<KnowledgeChunk> current = chunks.selectList(new Page<>(1, 1, false), Wrappers.<KnowledgeChunk>lambdaQuery()
                .select(KnowledgeChunk::getBatchId, KnowledgeChunk::getId)
                .eq(KnowledgeChunk::getDocumentId, doc).orderByAsc(KnowledgeChunk::getChunkNo));
        return current.isEmpty() ? null : current.get(0).getBatchId();
    }

    void checkVersion(KnowledgeDocument doc, KnowledgeChunkTask task) {
        if (!Objects.equals(doc.getSha256(), task.getSourceHash())
                || !Objects.equals(currentBatch(doc.getId()), task.getPreviousBatchId())) {
            throw new ClientException("原文件或正式切片已更新，请重新预览");
        }
    }
}
