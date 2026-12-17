package org.puregxl.ragent.rag.rag.service.impl;

import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.rag.conversation.ConversationStore;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;
import org.puregxl.ragent.rag.rag.core.memory.MemoryService;
import org.puregxl.ragent.rag.rag.pipeline.RagChatPipeline;
import org.puregxl.ragent.rag.rag.service.RagChatService;
import org.puregxl.ragent.rag.rag.task.ChatTask;
import org.puregxl.ragent.rag.rag.task.ChatTaskManager;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.UUID;
import java.util.concurrent.FutureTask;

@Service
public class RagChatServiceImpl implements RagChatService {

    private final RagChatPipeline pipeline;
    private final AsyncTaskExecutor executor;
    private final ChatTaskManager tasks;
    private final ConversationStore store;
    private final MemoryService memory;

    public RagChatServiceImpl(RagChatPipeline pipeline, @Qualifier("ragChatExecutor") AsyncTaskExecutor executor,
                              ChatTaskManager tasks, ConversationStore store, MemoryService memory) {
        this.pipeline = pipeline;
        this.executor = executor;
        this.tasks = tasks;
        this.store = store;
        this.memory = memory;
    }

    @Override
    public void chat(String question, String conversationId, boolean deepThinking, SseEmitter emitter) {
        String id = StringUtils.hasText(conversationId) ? conversationId : UUID.randomUUID().toString();
        // 在请求线程确定归属，异步问答和记忆读写共用同一个会话标识。
        ConversationKey key = new ConversationKey(UserContext.getUserId(), id);
        RagChatStream stream = new RagChatStream(emitter, store, key, memory);
        FutureTask<Void> routing = new FutureTask<>(() -> {
            try {
                stream.bind(pipeline.execute(key, stream.sequence(), question, deepThinking, stream));
            } catch (RuntimeException ex) {
                stream.onError(ex);
            }
        }, null);

        // 先注册再向客户端公布 taskId，排队期间也能直接取消 FutureTask。
        ChatTask task = tasks.register(key.getOwnerId(), routing, stream::onCancelled);
        emitter.onTimeout(() -> {
            stream.onTimeout();
            emitter.complete();
        });
        emitter.onError(error -> task.cancel());
        emitter.onCompletion(task::cancel);
        try {
            stream.open(task, question);
            executor.execute(routing);
        } catch (RuntimeException ex) {
            stream.onError(ex);
        }
    }

    @Override
    public void stop(String taskId) {
        if (!StringUtils.hasText(taskId)) {
            throw new ClientException("任务 ID 不能为空");
        }
        tasks.cancel(taskId, UserContext.getUserId());
    }
}
