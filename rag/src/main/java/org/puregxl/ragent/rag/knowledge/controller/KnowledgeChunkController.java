package org.puregxl.ragent.rag.knowledge.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.convention.Result;
import org.puregxl.ragent.framework.web.Results;
import org.puregxl.ragent.rag.knowledge.dto.request.*;
import org.puregxl.ragent.rag.knowledge.dto.response.KnowledgeDocumentPageResponse;
import org.puregxl.ragent.rag.knowledge.dto.response.KnowledgeDocumentResponse;
import org.puregxl.ragent.rag.knowledge.service.KnowledgeDocumentService;
import org.springframework.context.annotation.Profile;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * 保留现有类名，承载知识库下的文档上传、查询和管理入口；解析与切片由后续处理流程执行。
 * <p>文件保存至 RustFS，文档元数据保存至 PostgreSQL。</p>
 */
@RestController
@RequiredArgsConstructor
@Profile("pgsql")
@RequestMapping("/knowledge-base/{kb-id}/docs")
public class KnowledgeChunkController {
    private final KnowledgeDocumentService documentService;

    /**
     * 上传原文档并创建 PENDING 状态记录。
     * @param kbId 所属知识库 ID，必须存在且启用
     * @param file 待上传文件，不能为空
     * @param requestParam 可选展示名称和切分参数，通过 multipart 普通字段传入
     * @return 文档信息，ID 按字符串返回
     */
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<KnowledgeDocumentResponse> uploadKnowledgeDocument(@PathVariable("kb-id") Long kbId,
            @RequestPart(value = "file", required = false) MultipartFile file,
            @Valid @ModelAttribute KnowledgeDocumentUploadRequest requestParam) {
        return Results.success(documentService.uploadKnowledgeDocument(kbId, requestParam, file));
    }

    /** 查询指定知识库下的文档详情，禁用文档仍可查看。 */
    @GetMapping("/{id}")
    public Result<KnowledgeDocumentResponse> detail(@PathVariable("kb-id") Long kbId,
                                                     @PathVariable("id") Long id) {
        return Results.success(documentService.detail(kbId, id));
    }

    /** 按名称、启用状态和解析状态分页，默认每页 10 条。 */
    @GetMapping
    public Result<KnowledgeDocumentPageResponse> page(@PathVariable("kb-id") Long kbId,
            @Valid @ModelAttribute KnowledgeDocumentPageRequest request) {
        return Results.success(documentService.page(kbId, request));
    }

    /** 修改展示名称，不更换原文件或重置处理状态。 */
    @PutMapping("/{id}")
    public Result<Void> update(@PathVariable("kb-id") Long kbId, @PathVariable("id") Long id,
                              @Valid @RequestBody KnowledgeDocumentUpdateRequest request) {
        documentService.update(kbId, id, request);
        return Results.success();
    }

    /** 启用或禁用文档，保留所属切片各自的启用状态。 */
    @PatchMapping("/{id}/enabled")
    public Result<Void> setEnabled(@PathVariable("kb-id") Long kbId, @PathVariable("id") Long id,
                                  @Valid @RequestBody KnowledgeDocumentEnabledRequest request) {
        documentService.setEnabled(kbId, id, request.getEnabled());
        return Results.success();
    }

    /** 在同一事务内逻辑删除文档及所属切片，保留 RustFS 原文件与向量物理数据。 */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("kb-id") Long kbId, @PathVariable("id") Long id) {
        documentService.delete(kbId, id);
        return Results.success();
    }
}
