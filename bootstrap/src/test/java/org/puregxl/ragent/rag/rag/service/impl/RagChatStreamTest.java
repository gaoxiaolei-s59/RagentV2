package org.puregxl.ragent.rag.rag.service.impl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.puregxl.ragent.bootstrap.conversation.ConversationPgsqlTestSupport;
import org.puregxl.ragent.rag.conversation.dto.request.ConversationPageRequest;
import org.puregxl.ragent.rag.conversation.dto.response.ChatTurnResponse;
import org.puregxl.ragent.rag.conversation.enums.ChatTurnStatus;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;
import org.puregxl.ragent.rag.rag.core.memory.MemoryService;
import org.puregxl.ragent.rag.rag.task.ChatTask;
import org.puregxl.ragent.rag.rag.task.ChatTaskManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@EnabledIfSystemProperty(named = "memory.pgsql.test", matches = "true")
class RagChatStreamTest extends ConversationPgsqlTestSupport {

    private final ConversationKey key = new ConversationKey("1", "conv-1");
    private final MemoryService memory = mock(MemoryService.class);
    private RagChatStream stream;
    private final FutureTask<Void> routing = new FutureTask<>(() -> null);
    private final AtomicInteger cancellations = new AtomicInteger();
    private final ChatTaskManager tasks = new ChatTaskManager();
    private ChatTask task;

    @BeforeEach
    void openStream() {
        stream = new RagChatStream(new SseEmitter(), store, key, memory);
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
        ChatTurnResponse saved = store.history(key, new ConversationPageRequest(1, 10)).getRecords().get(0);
        verifyNoInteractions(memory);
        assertThat(saved.getAnswer()).isEqualTo("已生成");
        assertThat(saved.getStatus()).isEqualTo(ChatTurnStatus.CANCELLED);
        assertThat(store.recent(key, 2, 6)).isEmpty();
    }

    @Test
    void successfulTurnUpdatesMemoryOnceAfterSaving() {
        stream.onContent("完整回答");
        stream.onComplete();
        stream.onComplete();
        verify(memory).onTurnCompleted(key);
    }

    @Test
    void deletedConversationDoesNotUpdateMemory() {
        store.delete(key);
        stream.onContent("已删除");
        stream.onComplete();
        verifyNoInteractions(memory);
    }

    @Test
    void normalCompletionDoesNotCancelModel() {
        stream.onComplete();
        verifyNoInteractions(memory);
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
        verifyNoInteractions(memory);
        assertThat(tasks.get(task.id())).isNull();
        tasks.cancel(task.id(), "1");
        assertThat(routing.isCancelled()).isFalse();
    }
}
