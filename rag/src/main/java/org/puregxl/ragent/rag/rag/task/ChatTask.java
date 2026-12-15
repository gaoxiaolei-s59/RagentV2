package org.puregxl.ragent.rag.rag.task;

import org.puregxl.ragent.infra.chat.StreamCancellationHandle;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 一次生成任务。路由等待首包和模型持续输出分属两个线程。
 */
public final class ChatTask {

    private final String id = UUID.randomUUID().toString();
    private final String ownerId;
    private final Future<?> routing;
    private final CompletableFuture<StreamCancellationHandle> handle = new CompletableFuture<>();
    private final AtomicBoolean finished = new AtomicBoolean();
    private final Consumer<String> onCancelled;
    private final Consumer<ChatTask> onFinished;

    ChatTask(String ownerId, Future<?> routing, Consumer<String> onCancelled, Consumer<ChatTask> onFinished) {
        this.ownerId = ownerId;
        this.routing = routing;
        this.onCancelled = onCancelled;
        this.onFinished = onFinished;
    }

    public String id() {
        return id;
    }

    boolean belongsTo(String ownerId) {
        return this.ownerId.equals(ownerId);
    }

    public boolean isFinished() {
        return finished.get();
    }

    public void bind(StreamCancellationHandle cancellationHandle) {
        handle.complete(cancellationHandle);
    }

    /**
     * 正常完成、异常、取消共用一个终态，只有抢到终态的调用方可以发送结束事件。
     */
    public boolean finish() {
        if (!finished.compareAndSet(false, true)) {
            return false;
        }
        onFinished.accept(this);
        return true;
    }

    public void cancel() {
        if (!finish()) {
            return;
        }
        routing.cancel(true);
        // 首包已到但路由尚未返回时，在句柄绑定后立即取消。
        handle.thenAccept(StreamCancellationHandle::cancel);
        onCancelled.accept(id);
    }
}
