package org.puregxl.ragent.rag.rag.pipeline;

import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.convention.ChatMessage;
import org.puregxl.ragent.framework.convention.ChatRequest;
import org.puregxl.ragent.infra.chat.LLMService;
import org.puregxl.ragent.infra.chat.StreamCallback;
import org.puregxl.ragent.infra.chat.StreamCancellationHandle;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;
import org.puregxl.ragent.rag.rag.core.memory.MemoryService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.concurrent.CancellationException;

/**
 * 问答主链路。历史问答按时间正序排列，最后追加本轮问题。
 */
@Service
@RequiredArgsConstructor
public class RagChatPipeline {

    private final LLMService llmService;
    private final MemoryService memoryService;

    public StreamCancellationHandle execute(ConversationKey key, long sequence, String question,
                                            boolean deepThinking, StreamCallback callback) {
        ArrayList<ChatMessage> messages = new ArrayList<>(memoryService.load(key, sequence));
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException("加载记忆期间任务已取消");
        }
        messages.add(ChatMessage.user(question));
        ChatRequest request = ChatRequest.builder()
                .messages(messages)
                .thinking(deepThinking)
                .build();
        return llmService.streamChat(request, callback);
    }
}
