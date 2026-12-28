package org.puregxl.ragent.rag.rag.controller;

import lombok.RequiredArgsConstructor;
import org.puregxl.ragent.framework.convention.Result;
import org.puregxl.ragent.framework.validation.ChatQuestion;
import org.puregxl.ragent.framework.web.Results;
import org.puregxl.ragent.rag.rag.config.RagDefaultProperties;
import org.puregxl.ragent.rag.rag.service.RagChatService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RequiredArgsConstructor
@RestController
public class RagChatController {

    private final RagChatService ragChatService;

    private final RagDefaultProperties ragDefaultProperties;

    /**
     * 指定知识库时使用混合检索，省略时保持普通对话。未传会话 ID 时通过 meta 事件返回新 ID。
     */
    @GetMapping(value = "/rag/v3/chat", produces = "text/event-stream;charset=UTF-8")
    public SseEmitter chat(@RequestParam @ChatQuestion String question,
                           @RequestParam(required = false) String conversationId,
                           @RequestParam(required = false) Long knowledgeBaseId,
                           @RequestParam(required = false, defaultValue = "false") Boolean deepThinking) {
        SseEmitter sseEmitter = new SseEmitter(ragDefaultProperties.getSseTimeoutMs());
        ragChatService.chat(question, conversationId, deepThinking, knowledgeBaseId, sseEmitter);
        return sseEmitter;
    }

    /**
     * 停止 meta 事件指定的这一轮生成，重复停止成功返回。
     */
    @PostMapping("/rag/v3/chat/stop")
    public Result<Void> stop(@RequestParam String taskId) {
        ragChatService.stop(taskId);
        return Results.success();
    }
}
