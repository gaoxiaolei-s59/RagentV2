package org.puregxl.ragent.rag.rag.service.impl;

import cn.dev33.satoken.exception.NotRoleException;
import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.framework.context.UserInfoDTO;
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
    public void chat(String question, String conversationId, boolean deepThinking, Long knowledgeBaseId, SseEmitter emitter) {
        String id = StringUtils.hasText(conversationId) ? conversationId : UUID.randomUUID().toString();
        // 在请求线程确定归属，异步问答和记忆读写共用同一个会话标识。
        ConversationKey key = new ConversationKey(UserContext.getUserId(), id);
        // 请求线程先鉴权，避免越权请求创建会话。只复制服务端认证过的身份字段。
        UserInfoDTO identity = UserInfoDTO.builder().userId(key.getOwnerId())
                .role(UserContext.getUserContext().getRole()).build();
        if (knowledgeBaseId != null) {
            if (!"admin".equals(identity.getRole())) {
                throw new NotRoleException("admin");
            }
            if (knowledgeBaseId <= 0) {
                throw new ClientException("知识库 ID 无效");
            }
        }
        RagChatStream stream = new RagChatStream(emitter, store, key, memory, knowledgeBaseId);
        FutureTask<Void> routing = new FutureTask<>(() -> {
            try {
                UserContext.setUserContext(identity);
                stream.bind(pipeline.execute(key, stream.sequence(), question, deepThinking, knowledgeBaseId, stream));
            } catch (RuntimeException ex) {
                stream.onError(ex);
            } finally {
                UserContext.removeUserContext();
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
