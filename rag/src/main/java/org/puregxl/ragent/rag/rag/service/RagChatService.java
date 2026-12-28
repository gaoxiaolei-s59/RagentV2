package org.puregxl.ragent.rag.rag.service;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

public interface RagChatService {

    void chat(String question, String conversationId, boolean deepThinking, Long knowledgeBaseId, SseEmitter emitter);

    void stop(String taskId);
}
