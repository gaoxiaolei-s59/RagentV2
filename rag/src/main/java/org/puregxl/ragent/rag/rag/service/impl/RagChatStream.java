package org.puregxl.ragent.rag.rag.service.impl;

import lombok.extern.slf4j.Slf4j;
import org.puregxl.ragent.framework.web.SseEmitterSender;
import org.puregxl.ragent.infra.chat.StreamCallback;
import org.puregxl.ragent.infra.chat.StreamCancellationHandle;
import org.puregxl.ragent.rag.conversation.ConversationStore;
import org.puregxl.ragent.rag.conversation.enums.ChatTurnStatus;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;
import org.puregxl.ragent.rag.rag.core.memory.MemoryService;
import org.puregxl.ragent.rag.rag.task.ChatTask;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 每轮问答独享一个回调，串行发送增量和终态事件，避免停止后追加正文。
 */
@Slf4j
final class RagChatStream implements StreamCallback {

    private final SseEmitterSender sender;
    private final ConversationStore store;
    private final ConversationKey key;
    private final StringBuilder answer = new StringBuilder();
    private final MemoryService memory;
    private final Instant requestedAt = Instant.now();
    private String question;
    private long sequence;
    private boolean timedOut;
    private final String traceId = UUID.randomUUID().toString();
    private final long started = System.nanoTime();
    private ChatTask task;
    private long firstContentMs = -1;

    RagChatStream(SseEmitter emitter, ConversationStore store, ConversationKey key, MemoryService memory) {
        sender = new SseEmitterSender(emitter);
        this.store = store;
        this.key = key;
        this.memory = memory;
    }

    void open(ChatTask task, String question) {
        this.task = task;
        this.question = question;
        sequence = store.begin(key, task.id(), traceId, question);
        sender.sendEvent("meta", Map.of("conversationId", key.getConversationId(), "traceId", traceId, "taskId", task.id()));
    }

    long sequence() {
        return sequence;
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
        answer.append(content);
        sender.sendEvent("content", Map.of("delta", content));
    }

    @Override
    public synchronized void onComplete() {
        if (task.finish()) {
            if (!save(ChatTurnStatus.COMPLETED)) {
                sender.sendEvent("error", Map.of("message", "回答已生成，但保存会话失败"));
                sender.complete();
                return;
            }
            var profileUpdate = answer.toString().isBlank() ? MemoryService.ProfileUpdate.NONE
                    : memory.onTurnCompleted(key, question, requestedAt);
            long elapsed = elapsedMs();
            sender.sendEvent("done", profileUpdate == null || profileUpdate == MemoryService.ProfileUpdate.NONE
                    ? Map.of("elapsedMs", elapsed)
                    : Map.of("elapsedMs", elapsed, "profileUpdate", profileUpdate.name()));
            sender.complete();
            log.info("问答完成 traceId={} firstContentMs={} elapsedMs={}", traceId, firstContentMs, elapsed);
        }
    }

    @Override
    public synchronized void onError(Throwable error) {
        if (task.finish()) {
            save(ChatTurnStatus.FAILED);
            sender.sendEvent("error", Map.of("message", "暂时无法生成回答，请稍后重试"));
            sender.complete();
            log.warn("问答失败 traceId={} elapsedMs={}", traceId, elapsedMs(), error);
        }
    }

    synchronized void onTimeout() {
        timedOut = true;
        task.cancel();
    }

    synchronized void onCancelled(String taskId) {
        save(timedOut ? ChatTurnStatus.TIMEOUT : ChatTurnStatus.CANCELLED);
        long elapsed = elapsedMs();
        sender.sendEvent("cancelled", Map.of("taskId", taskId, "elapsedMs", elapsed));
        sender.complete();
        log.info("问答取消 traceId={} taskId={} elapsedMs={}", traceId, taskId, elapsed);
    }

    private boolean save(ChatTurnStatus status) {
        if (sequence == 0) {
            return false;
        }
        try {
            return store.finish(key, task.id(), answer.toString(), status);
        } catch (RuntimeException ex) {
            log.error("保存问答失败 traceId={} status={}", traceId, status, ex);
            return false;
        }
    }

    private long elapsedMs() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }
}
