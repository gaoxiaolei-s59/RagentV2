package org.puregxl.ragent.rag.rag.service.impl;

import cn.dev33.satoken.stp.StpUtil;
import jakarta.servlet.http.HttpServletRequest;
import org.puregxl.ragent.framework.exception.ClientException;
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
import java.util.concurrent.RejectedExecutionException;

@Service
public class RagChatServiceImpl implements RagChatService {

    private final RagChatPipeline pipeline;
    private final AsyncTaskExecutor executor;
    private final ChatTaskManager tasks;
    private final HttpServletRequest request;

    public RagChatServiceImpl(RagChatPipeline pipeline, @Qualifier("ragChatExecutor") AsyncTaskExecutor executor,
                              ChatTaskManager tasks, HttpServletRequest request) {
        this.pipeline = pipeline;
        this.executor = executor;
        this.tasks = tasks;
        this.request = request;
    }

    @Override
    public void chat(String question, String conversationId, boolean deepThinking, SseEmitter emitter) {
        String id = StringUtils.hasText(conversationId) ? conversationId : UUID.randomUUID().toString();
        RagChatStream stream = new RagChatStream(emitter);
        FutureTask<Void> routing = new FutureTask<>(() -> {
            try {
                stream.bind(pipeline.execute(question, deepThinking, stream));
            } catch (RuntimeException ex) {
                stream.onError(ex);
            }
        }, null);

        // 先注册再向客户端公布 taskId，排队期间也能直接取消 FutureTask。
        ChatTask task = tasks.register(currentOwner(), routing, stream::onCancelled);
        emitter.onTimeout(() -> {
            task.cancel();
            emitter.complete();
        });
        emitter.onError(error -> task.cancel());
        emitter.onCompletion(task::cancel);
        stream.open(task, id);
        try {
            executor.execute(routing);
        } catch (RejectedExecutionException ex) {
            stream.onError(ex);
        }
    }

    @Override
    public void stop(String taskId) {
        if (!StringUtils.hasText(taskId)) {
            throw new ClientException("任务 ID 不能为空");
        }
        tasks.cancel(taskId, currentOwner());
    }

    // 必须在请求线程中获取身份。免登录环境按浏览器会话隔离任务。
    private String currentOwner() {
        Object loginId = StpUtil.getLoginIdDefaultNull();
        return loginId == null ? "session:" + request.getSession().getId() : "user:" + loginId;
    }
}
