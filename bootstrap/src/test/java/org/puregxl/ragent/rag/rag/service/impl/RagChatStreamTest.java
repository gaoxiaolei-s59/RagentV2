package org.puregxl.ragent.rag.rag.service.impl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.puregxl.ragent.bootstrap.conversation.ConversationPgsqlTestSupport;
import org.puregxl.ragent.rag.conversation.dto.request.ConversationPageRequest;
import org.puregxl.ragent.rag.conversation.enums.ChatTurnStatus;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;
import org.puregxl.ragent.rag.rag.task.ChatTask;
import org.puregxl.ragent.rag.rag.task.ChatTaskManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfSystemProperty(named = "memory.pgsql.test", matches = "true")
class RagChatStreamTest extends ConversationPgsqlTestSupport {

    private final ConversationKey key = new ConversationKey("1", "conv-1");
    private RagChatStream stream;
    private final FutureTask<Void> routing = new FutureTask<>(() -> null);
    private final AtomicInteger cancellations = new AtomicInteger();
    private final ChatTaskManager tasks = new ChatTaskManager();
    private ChatTask task;

    @BeforeEach
    void openStream() {
        stream = new RagChatStream(new SseEmitter(), store, key);
        task = tasks.register("1", routing, stream::onCancelled);
        stream.open(task, "问题");
    }

    @Test
    void disconnectBeforeFirstPacketCancelsLateHandle() {
        task.cancel();
        assertThat(tasks.get(task.id())).isNull();
        assertThat(routing.isCancelled()).isTrue();
        stream.bind(cancellations::incrementAndGet);
        assertThat(cancellations.get()).isOne();
    }

    @Test
    void timeoutFollowedByDisconnectCancelsOnce() {
        stream.bind(cancellations::incrementAndGet);
        stream.onContent("半段");
        stream.onTimeout();
        task.cancel();
        assertThat(cancellations.get()).isOne();
        assertThat(store.history(key, new ConversationPageRequest(1, 10)).getRecords().get(0).getStatus())
                .isEqualTo(ChatTurnStatus.TIMEOUT);
        assertThat(store.recent(key, 2, 6)).isEmpty();
    }

    @Test
    void cancelledAnswerIsVisibleOnlyInHistory() {
        stream.onThinking("思考片段");
        stream.onContent("已生成");
        task.cancel();
        stream.onContent("迟到内容");
        stream.onComplete();
        var saved = store.history(key, new ConversationPageRequest(1, 10)).getRecords().get(0);
        assertThat(saved.getAnswer()).isEqualTo("已生成");
        assertThat(saved.getStatus()).isEqualTo(ChatTurnStatus.CANCELLED);
        assertThat(store.recent(key, 2, 6)).isEmpty();
    }

    @Test
    void normalCompletionDoesNotCancelModel() {
        stream.onComplete();
        stream.bind(cancellations::incrementAndGet);
        assertThat(tasks.get(task.id())).isNull();
        task.cancel();
        assertThat(cancellations.get()).isZero();
    }

    @Test
    void stopTargetsOnlyOneTaskAndSkipsQueuedWork() {
        AtomicInteger starts = new AtomicInteger();
        FutureTask<Void> queued = new FutureTask<>(starts::incrementAndGet, null);
        ChatTask other = tasks.register("1", queued, id -> {});
        tasks.cancel(other.id(), "1");
        queued.run();
        assertThat(starts.get()).isZero();
        assertThat(tasks.get(other.id())).isNull();
        assertThat(tasks.get(task.id())).isSameAs(task);
    }

    @Test
    void errorRemovesTaskBeforeLaterCancellation() {
        stream.onError(new IllegalStateException("model unavailable"));
        assertThat(tasks.get(task.id())).isNull();
        tasks.cancel(task.id(), "1");
        assertThat(routing.isCancelled()).isFalse();
    }
}
