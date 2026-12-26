package org.puregxl.ragent.rag.knowledge.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.framework.convention.Result;
import org.puregxl.ragent.framework.retrieval.RetrievalService;
import org.puregxl.ragent.framework.retrieval.model.RetrievalRequest;
import org.puregxl.ragent.framework.retrieval.model.RetrievalResult;
import org.puregxl.ragent.framework.web.Results;
import org.puregxl.ragent.rag.knowledge.dto.request.KnowledgeRetrievalRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 独立验证知识库召回结果，不创建会话或触发大模型回答。 */
@RestController
@Profile("pgsql")
@RequiredArgsConstructor
@RequestMapping("/knowledge-base/{kb-id}")
public class KnowledgeRetrievalController {
    private final RetrievalService retrievalService;

    /** 只在指定的知识库中执行一次检索。 */
    @PostMapping("/retrieve")
    public Result<RetrievalResult> retrieve(@PathVariable("kb-id") Long knowledgeBaseId,
                                           @Valid @RequestBody KnowledgeRetrievalRequest input) {
        RetrievalRequest request = RetrievalRequest.builder()
                .userId(UserContext.getUserId())
                .knowledgeBaseIds(List.of(knowledgeBaseId))
                .query(input.getQuery())
                .mode(input.getMode())
                .topK(input.getTopK())
                .scoreThreshold(input.getScoreThreshold())
                .build();
        return Results.success(retrievalService.retrieve(request));
    }
}
