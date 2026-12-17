package org.puregxl.ragent.rag;

import jakarta.validation.Valid;
import org.puregxl.ragent.framework.convention.Result;
import org.puregxl.ragent.framework.convention.RetrievedChunk;
import org.puregxl.ragent.framework.web.Results;
import org.puregxl.ragent.infra.chat.LLMService;
import org.puregxl.ragent.infra.embedding.EmbeddingService;
import org.puregxl.ragent.infra.rerank.RerankService;
import org.puregxl.ragent.infra.token.TokenCounterService;
import org.puregxl.ragent.rag.dto.request.RagRerankRequest;
import org.puregxl.ragent.rag.dto.request.RagTextRequest;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** 通过接口注入自动装配的基础服务，提供可直接调用的能力验证入口。 */
@RestController
@RequestMapping("/api/rag")
public class RagController {

    private final LLMService llm;
    private final EmbeddingService embedding;
    private final RerankService rerank;
    private final TokenCounterService tokens;

    public RagController(LLMService llm, EmbeddingService embedding,
                         RerankService rerank, TokenCounterService tokens) {
        this.llm = llm;
        this.embedding = embedding;
        this.rerank = rerank;
        this.tokens = tokens;
    }

    /** 单次非流式问答，直接返回模型生成的正文。 */
    @PostMapping("/chat")
    Result<String> chat(@Valid @RequestBody RagTextRequest input) {
        return Results.success(llm.chat(input.getText()));
    }

    /** 将一段文本转换为向量，返回按维度排列的数值。 */
    @PostMapping("/embedding")
    Result<List<Float>> embedding(@Valid @RequestBody RagTextRequest input) {
        return Results.success(embedding.embed(input.getText()));
    }

    /** 按查询相关性对候选片段重新排序，返回保留的片段。 */
    @PostMapping("/rerank")
    Result<List<RetrievedChunk>> rerank(@Valid @RequestBody RagRerankRequest input) {
        return Results.success(rerank.rerank(input.getQuery(), input.getCandidates(), input.getTopN()));
    }

    /** 估算输入文本的 Token 数量。 */
    @PostMapping("/tokens")
    Result<Integer> tokens(@Valid @RequestBody RagTextRequest input) {
        return Results.success(tokens.countTokens(input.getText()));
    }
}
