package org.puregxl.ragent.rag.rag.pipeline;

import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.convention.ChatMessage;
import org.puregxl.ragent.framework.convention.ChatRequest;
import org.puregxl.ragent.infra.chat.LLMService;
import org.puregxl.ragent.infra.chat.StreamCallback;
import org.puregxl.ragent.infra.chat.StreamCancellationHandle;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 问答主链路。当前只组装本轮消息并调用模型，流式传输由调用方负责。
 */
@Service
@RequiredArgsConstructor
public class RagChatPipeline {

    private final LLMService llmService;

    public StreamCancellationHandle execute(String question, boolean deepThinking, StreamCallback callback) {
        ChatRequest request = ChatRequest.builder()
                .messages(List.of(ChatMessage.user(question)))
                .thinking(deepThinking)
                .build();
        return llmService.streamChat(request, callback);
    }
}
