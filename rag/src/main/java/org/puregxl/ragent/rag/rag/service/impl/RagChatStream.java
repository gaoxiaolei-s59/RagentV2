package org.puregxl.ragent.rag.rag.service.impl;

import lombok.extern.slf4j.Slf4j;
import org.puregxl.ragent.framework.web.SseEmitterSender;
import org.puregxl.ragent.infra.chat.StreamCancellationHandle;
import org.puregxl.ragent.rag.conversation.ConversationStore;
import org.puregxl.ragent.rag.conversation.enums.ChatTurnStatus;
import org.puregxl.ragent.rag.conversation.model.ChatCitation;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;
import org.puregxl.ragent.rag.rag.core.memory.MemoryService;
import org.puregxl.ragent.rag.rag.pipeline.RagChatPipeline;
import org.puregxl.ragent.rag.rag.pipeline.RagStreamCallback;
import org.puregxl.ragent.rag.rag.pipeline.RetrievalStats;
import org.puregxl.ragent.rag.rag.task.ChatTask;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 每轮问答独享一个回调，串行发送增量和终态事件，避免停止后追加正文。
 */
@Slf4j
final class RagChatStream implements RagStreamCallback {

    private final SseEmitterSender sender;
    private final ConversationStore store;
    private final ConversationKey key;
    private final StringBuilder answer = new StringBuilder();
    private final MemoryService memory;
    private final Long knowledgeBaseId;
    private CitationFilter references;
    private long sequence;
    private boolean timedOut;
    private final String traceId = UUID.randomUUID().toString();
    private final long started = System.nanoTime();
    private ChatTask task;
    private long firstContentMs = -1;

    RagChatStream(SseEmitter emitter, ConversationStore store, ConversationKey key, MemoryService memory) {
        this(emitter, store, key, memory, null);
    }

    RagChatStream(SseEmitter emitter, ConversationStore store, ConversationKey key, MemoryService memory,
                  Long knowledgeBaseId) {
        this.knowledgeBaseId = knowledgeBaseId;
        sender = new SseEmitterSender(emitter);
        this.store = store;
        this.key = key;
        this.memory = memory;
    }

    void open(ChatTask task, String question) {
        this.task = task;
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
    public boolean isFinished() {
        return task.isFinished();
    }

    @Override
    public synchronized void onRetrieval(RetrievalStats stats, List<ChatCitation> sources) {
        if (task.isFinished()) {
            return;
        }
        references = new CitationFilter(sources);
        sender.sendEvent("retrieval", Map.of("knowledgeBaseId", knowledgeBaseId.toString(),
                "mode", "HYBRID", "hitCount", stats.getHitCount(), "selected", sources.size(),
                "elapsedMs", stats.elapsedMs(), "rewritten", stats.isRewritten(), "rewriteMs", stats.getRewriteMs(),
                "recallMs", stats.getRecallMs(), "rerankMs", stats.getRerankMs(), "relevantCount", stats.getRelevantCount()));
        log.info("知识库检索 traceId={} stats={} selected={}", traceId, stats, sources.size());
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
        String delta = references == null ? content
                : references.accept(content, citation -> sender.sendEvent("citation", citation));
        if (!task.isFinished()) {
            append(delta);
        }
    }

    private void append(String content) {
        if (content.isEmpty()) {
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
            if (references != null) {
                append(references.flush());
            }
            if (!save(ChatTurnStatus.COMPLETED)) {
                sender.sendEvent("error", Map.of("message", "回答已生成，但保存会话失败"));
                sender.complete();
                return;
            }
            if (!answer.toString().isBlank()) {
                memory.onTurnCompleted(key);
            }
            long elapsed = elapsedMs();
            sender.sendEvent("done", Map.of("elapsedMs", elapsed));
            sender.complete();
            log.info("问答完成 traceId={} firstContentMs={} elapsedMs={}", traceId, firstContentMs, elapsed);
        }
    }

    @Override
    public synchronized void onError(Throwable error) {
        if (task.finish()) {
            save(ChatTurnStatus.FAILED);
            String message = error instanceof RagChatPipeline.RetrievalFailure
                    ? error.getMessage() : "暂时无法生成回答，请稍后重试";
            sender.sendEvent("error", Map.of("message", message));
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
            if (knowledgeBaseId == null) {
                return store.finish(key, task.id(), answer.toString(), status);
            }
            return store.finish(key, task.id(), answer.toString(), status, knowledgeBaseId,
                    references == null ? List.of() : references.citations());
        } catch (RuntimeException ex) {
            log.error("保存问答失败 traceId={} status={}", traceId, status, ex);
            return false;
        }
    }

    private long elapsedMs() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }
}
