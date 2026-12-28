package org.puregxl.ragent.rag.rag.pipeline;

import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.convention.ChatMessage;
import org.puregxl.ragent.framework.convention.ChatRequest;
import org.puregxl.ragent.framework.retrieval.RetrievalService;
import org.puregxl.ragent.framework.retrieval.model.RetrievalMode;
import org.puregxl.ragent.framework.retrieval.model.RetrievalRequest;
import org.puregxl.ragent.framework.retrieval.model.RetrievalResult;
import org.puregxl.ragent.infra.chat.LLMService;
import org.puregxl.ragent.infra.chat.StreamCancellationHandle;
import org.puregxl.ragent.infra.chat.StreamCancellationHandles;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;
import org.puregxl.ragent.rag.rag.core.memory.MemoryService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;

/**
 * 问答主链路。历史问答按时间正序排列，最后追加本轮问题。
 */
@Service
@RequiredArgsConstructor
public class RagChatPipeline {

    private final LLMService llmService;
    private final MemoryService memoryService;
    private final RetrievalService retrieval;
    private final RagPromptBuilder prompts;

    public StreamCancellationHandle execute(ConversationKey key, long sequence, String question,
                                            boolean deepThinking, Long knowledgeBaseId, RagStreamCallback callback) {
        checkActive(callback);
        List<ChatMessage> history = memoryService.load(key, sequence);
        checkActive(callback);
        ChatRequest.ChatRequestBuilder request = ChatRequest.builder().thinking(deepThinking);
        if (knowledgeBaseId == null) {
            List<ChatMessage> messages = new ArrayList<>(history);
            messages.add(ChatMessage.user(question));
            request.messages(messages);
        } else {
            RetrievalResult result;
            try {
                result = retrieval.retrieve(RetrievalRequest.builder()
                        .userId(key.getOwnerId()).knowledgeBaseIds(List.of(knowledgeBaseId))
                        .query(question).mode(RetrievalMode.HYBRID).build());
            } catch (RuntimeException failure) {
                checkActive(callback);
                throw new RetrievalFailure(failure);
            }
            checkActive(callback);
            RagPrompt prompt = prompts.build(history, question, result.getHits());
            checkActive(callback);
            callback.onRetrieval(result.getHits().size(), result.getElapsedMs(), prompt.getSources());
            checkActive(callback);
            if (prompt.getSources().isEmpty()) {
                callback.onContent("当前知识库可用资料不足，无法依据原文回答这个问题。");
                callback.onComplete();
                return StreamCancellationHandles.noop();
            }
            request.messages(prompt.getMessages()).maxTokens(prompts.outputLimit());
        }
        checkActive(callback);
        return llmService.streamChat(request.build(), callback);
    }

    private void checkActive(RagStreamCallback callback) {
        if (callback.isFinished() || Thread.currentThread().isInterrupted()) {
            throw new CancellationException("问答任务已取消");
        }
    }

    /** 对客户端只暴露检索阶段，具体模型或数据库错误留在日志中。 */
    public static class RetrievalFailure extends RuntimeException {
        RetrievalFailure(Throwable cause) {
            super("知识库检索失败，请检查知识库状态或稍后重试", cause);
        }
    }
}
