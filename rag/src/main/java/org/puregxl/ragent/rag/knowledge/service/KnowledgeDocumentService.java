package org.puregxl.ragent.rag.knowledge.service;

import org.puregxl.ragent.rag.knowledge.dto.request.KnowledgeDocumentUploadRequest;
import org.puregxl.ragent.rag.knowledge.dto.request.KnowledgeDocumentPageRequest;
import org.puregxl.ragent.rag.knowledge.dto.request.KnowledgeDocumentUpdateRequest;
import org.puregxl.ragent.rag.knowledge.dto.response.KnowledgeDocumentPageResponse;
import org.puregxl.ragent.rag.knowledge.dto.response.KnowledgeDocumentResponse;
import org.springframework.web.multipart.MultipartFile;

/**
 * 文档上传与管理业务契约，所有操作均限定所属知识库。
 */
public interface KnowledgeDocumentService {
    /**
     * 将文件上传到 RustFS 并保存待处理文档记录。
     */
    KnowledgeDocumentResponse uploadKnowledgeDocument(Long knowledgeBaseId,
                                                      KnowledgeDocumentUploadRequest request, MultipartFile file);

    /**
     * 查询文档详情，禁用记录仍可查看。
     */
    KnowledgeDocumentResponse detail(Long knowledgeBaseId, Long documentId);

    /**
     * 按知识库和文档 ID 打开原件，下载使用原始文件名。
     */
    KnowledgeDocumentFile download(Long knowledgeBaseId, Long documentId);

    /**
     * 打开可内联展示的原件，暂支持 PDF 和 UTF-8 文本。
     */
    KnowledgeDocumentFile preview(Long knowledgeBaseId, Long documentId);

    /**
     * 按知识库和筛选条件分页。
     */
    KnowledgeDocumentPageResponse page(Long knowledgeBaseId, KnowledgeDocumentPageRequest request);

    /**
     * 只修改展示名称。
     */
    void update(Long knowledgeBaseId, Long documentId, KnowledgeDocumentUpdateRequest request);

    /**
     * 修改文档自身启用状态。
     */
    void setEnabled(Long knowledgeBaseId, Long documentId, boolean enabled);

    /**
     * 级联逻辑删除文档与切片，保留原文件。
     */
    void delete(Long knowledgeBaseId, Long documentId);
}
