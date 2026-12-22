package org.puregxl.ragent.rag.knowledge.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.convention.Result;
import org.puregxl.ragent.framework.web.Results;
import org.puregxl.ragent.rag.knowledge.dto.request.*;
import org.puregxl.ragent.rag.knowledge.dto.response.*;
import org.puregxl.ragent.rag.knowledge.service.KnowledgeChunkService;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

/** 当前文档的试切、发布和正式切片查询。 */
@RestController
@Profile("pgsql")
@RequiredArgsConstructor
@RequestMapping("/knowledge-base/{kb-id}/docs/{document-id}/chunks")
public class KnowledgeChunkController {
    private final KnowledgeChunkService service;

    /** 仅提交切分任务，完成后凭 taskId 分页查询预览。 */
    @PostMapping("/preview")
    public Result<ChunkTaskResponse> preview(@PathVariable("kb-id") Long kb, @PathVariable("document-id") Long doc,
            @Valid @RequestBody(required = false) ChunkPreviewRequest request) {
        return Results.success(service.preview(kb, doc, request == null ? new ChunkPreviewRequest() : request));
    }

    @GetMapping("/preview/{previewId}")
    public Result<ChunkPageResponse> previewPage(@PathVariable("kb-id") Long kb, @PathVariable("document-id") Long doc,
            @PathVariable Long previewId, @Valid @ModelAttribute ChunkPageRequest request) {
        return Results.success(service.previewPage(kb, doc, previewId, request));
    }

    /** 只确认已有的预览，后台发布不会重新读取原文件。 */
    @PostMapping("/confirm")
    public Result<ChunkTaskResponse> confirm(@PathVariable("kb-id") Long kb, @PathVariable("document-id") Long doc,
            @Valid @RequestBody ChunkConfirmRequest request) {
        return Results.success(service.confirm(kb, doc, request.getPreviewId()));
    }

    @GetMapping("/tasks/{taskId}")
    public Result<ChunkTaskResponse> task(@PathVariable("kb-id") Long kb, @PathVariable("document-id") Long doc,
            @PathVariable Long taskId) {
        return Results.success(service.task(kb, doc, taskId));
    }

    @PostMapping("/tasks/{taskId}/retry")
    public Result<ChunkTaskResponse> retry(@PathVariable("kb-id") Long kb, @PathVariable("document-id") Long doc,
            @PathVariable Long taskId) {
        return Results.success(service.retry(kb, doc, taskId));
    }

    @GetMapping
    public Result<ChunkPageResponse> page(@PathVariable("kb-id") Long kb, @PathVariable("document-id") Long doc,
            @Valid @ModelAttribute ChunkPageRequest request) {
        return Results.success(service.page(kb, doc, request));
    }

    @GetMapping("/{id}")
    public Result<ChunkResponse> detail(@PathVariable("kb-id") Long kb, @PathVariable("document-id") Long doc,
            @PathVariable Long id) {
        return Results.success(service.detail(kb, doc, id));
    }
}
