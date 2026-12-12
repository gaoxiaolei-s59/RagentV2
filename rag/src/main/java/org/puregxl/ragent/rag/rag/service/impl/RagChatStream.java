package org.puregxl.ragent.rag.rag.service.impl;

import lombok.extern.slf4j.Slf4j;
import org.puregxl.ragent.framework.web.SseEmitterSender;
import org.puregxl.ragent.infra.chat.StreamCallback;
import org.puregxl.ragent.infra.chat.StreamCancellationHandle;
import org.puregxl.ragent.rag.rag.task.ChatTask;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** 每轮问答独享一个回调，串行发送增量和终态事件，避免停止后追加正文。 */
@Slf4j
final class RagChatStream implements StreamCallback {

    private final SseEmitterSender sender;
    private final String traceId = UUID.randomUUID().toString();
    private final long started = System.nanoTime();
    private ChatTask task;
    private long firstContentMs = -1;

    RagChatStream(SseEmitter emitter) {
        sender = new SseEmitterSender(emitter);
    }

    void open(ChatTask task, String conversationId) {
        this.task = task;
        sender.sendEvent("meta", Map.of("conversationId", conversationId, "traceId", traceId, "taskId", task.id()));
    }

    void bind(StreamCancellationHandle handle) {
        task.bind(handle);
    }

    @Override
    public synchronized void onThinking(String content) {
        if (!task.isFinished()) {
            sender.sendEvent("thinking", Map.of("delta", content));
        }
    }

    @Override
    public synchronized void onContent(String content) {
        if (task.isFinished()) {
            return;
        }
        if (firstContentMs < 0) {
            firstContentMs = elapsedMs();
        }
        sender.sendEvent("content", Map.of("delta", content));
    }

    @Override
    public synchronized void onComplete() {
        if (task.finish()) {
            long elapsed = elapsedMs();
            sender.sendEvent("done", Map.of("elapsedMs", elapsed));
            sender.complete();
            log.info("问答完成 traceId={} firstContentMs={} elapsedMs={}", traceId, firstContentMs, elapsed);
        }
    }

    @Override
    public synchronized void onError(Throwable error) {
        if (task.finish()) {
            sender.sendEvent("error", Map.of("message", "暂时无法生成回答，请稍后重试"));
            sender.complete();
            log.warn("问答失败 traceId={} elapsedMs={}", traceId, elapsedMs(), error);
        }
    }

    synchronized void onCancelled(String taskId) {
        long elapsed = elapsedMs();
        sender.sendEvent("cancelled", Map.of("taskId", taskId, "elapsedMs", elapsed));
        sender.complete();
        log.info("问答取消 traceId={} taskId={} elapsedMs={}", traceId, taskId, elapsed);
    }

    private long elapsedMs() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }
}
