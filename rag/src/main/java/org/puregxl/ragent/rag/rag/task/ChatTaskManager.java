package org.puregxl.ragent.rag.rag.task;

import org.puregxl.ragent.framework.exception.ClientException;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/**
 * 仅保存当前实例上正在执行的问答任务。
 */
@Component
public class ChatTaskManager {

    private final ConcurrentMap<String, ChatTask> tasks = new ConcurrentHashMap<>();

    public ChatTask register(String ownerId, Future<?> routing, Consumer<String> onCancelled) {
        ChatTask task = new ChatTask(ownerId, routing, onCancelled, this::remove);
        tasks.put(task.id(), task);
        return task;
    }

    public ChatTask get(String taskId) {
        return tasks.get(taskId);
    }

    public void cancel(String taskId, String ownerId) {
        ChatTask task = get(taskId);
        if (task == null) {
            return;
        }
        if (!task.belongsTo(ownerId)) {
            throw new ClientException("无权停止该问答任务");
        }
        task.cancel();
    }

    private void remove(ChatTask task) {
        tasks.remove(task.id(), task);
    }
}
