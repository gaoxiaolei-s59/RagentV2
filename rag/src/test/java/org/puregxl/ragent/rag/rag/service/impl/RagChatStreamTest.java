package org.puregxl.ragent.rag.rag.service.impl;

import org.junit.jupiter.api.Test;
import org.puregxl.ragent.rag.rag.task.ChatTask;
import org.puregxl.ragent.rag.rag.task.ChatTaskManager;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class RagChatStreamTest {

    private final RagChatStream stream = new RagChatStream(new SseEmitter());
    private final FutureTask<Void> routing = new FutureTask<>(() -> null);
    private final AtomicInteger cancellations = new AtomicInteger();
    private final ChatTaskManager tasks = new ChatTaskManager();
    private final ChatTask task = tasks.register("user:1", routing, stream::onCancelled);

    RagChatStreamTest() {
        stream.open(task, "conv-1");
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
        task.cancel();
        task.cancel();
        assertThat(cancellations.get()).isOne();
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
        ChatTask other = tasks.register("user:1", queued, id -> {});
        tasks.cancel(other.id(), "user:1");
        queued.run();
        assertThat(starts.get()).isZero();
        assertThat(tasks.get(other.id())).isNull();
        assertThat(tasks.get(task.id())).isSameAs(task);
    }

    @Test
    void errorRemovesTaskBeforeLaterCancellation() {
        stream.onError(new IllegalStateException("model unavailable"));
        assertThat(tasks.get(task.id())).isNull();
        tasks.cancel(task.id(), "user:1");
        assertThat(routing.isCancelled()).isFalse();
    }
}
