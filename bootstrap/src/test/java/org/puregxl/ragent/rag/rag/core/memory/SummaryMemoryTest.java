package org.puregxl.ragent.rag.rag.core.memory;

import org.junit.jupiter.api.Test;
import org.puregxl.ragent.framework.convention.ChatMessage;
import org.puregxl.ragent.infra.chat.LLMService;
import org.puregxl.ragent.infra.token.HeuristicTokenCounterService;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;
import org.puregxl.ragent.rag.rag.core.memory.entity.ConversationSummary;
import org.puregxl.ragent.rag.rag.core.memory.summary.SummaryMemoryService;
import org.puregxl.ragent.rag.rag.core.memory.summary.SummaryStore;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SummaryMemoryTest {

    @Test
    void loadsOnlyTheCurrentConversationsSummaryAndUncoveredTurns() {
        var key = new ConversationKey("user", "first");
        var other = new ConversationKey("user", "second");
        var shortTerm = mock(ShortTermMemoryService.class);
        var summaries = mock(SummaryMemoryService.class);
        var memory = new DefaultMemoryService(shortTerm, summaries);
        var summary = new ConversationSummary();
        summary.setLastSeq(2L);
        summary.setSummary("已决定使用 PostgreSQL");
        when(summaries.load(key, 4)).thenReturn(summary);
        when(shortTerm.loadAfter(key, 4, 2)).thenReturn(List.of(
                ChatMessage.user("请记住我的职业是工程师"), ChatMessage.assistant("收到")));

        var messages = memory.load(key, 4);
        assertThat(messages).extracting(ChatMessage::getRole).containsExactly(
                ChatMessage.Role.SYSTEM, ChatMessage.Role.USER, ChatMessage.Role.USER, ChatMessage.Role.ASSISTANT);
        assertThat(messages.get(1).getContent()).isEqualTo("{\"summary\":\"已决定使用 PostgreSQL\"}");
        assertThat(memory.load(other, 1)).isEmpty();
        memory.onTurnCompleted(key);
        verify(summaries).schedule(key);
    }

    @Test
    void keepsRecentTurnsWhenSummaryIsUnavailable() {
        var key = new ConversationKey("user", "chat");
        var shortTerm = mock(ShortTermMemoryService.class);
        var summaries = mock(SummaryMemoryService.class);
        when(summaries.load(key, 2)).thenThrow(new IllegalStateException());
        var recent = List.of(ChatMessage.user("你好"), ChatMessage.assistant("你好"));
        when(shortTerm.loadAfter(key, 2, 0)).thenReturn(recent);
        assertThat(new DefaultMemoryService(shortTerm, summaries).load(key, 2)).isEqualTo(recent);
    }

    @Test
    void coalescesQueuedUpdatesAndReschedulesCompletionsDuringRefresh() {
        var queue = new ArrayDeque<Runnable>();
        var key = new ConversationKey("user", "chat");
        var store = mock(SummaryStore.class);
        var service = new SummaryMemoryService(store, mock(LLMService.class),
                new HeuristicTokenCounterService(), queue::add, 100, 8);
        when(store.pending(key, 8)).thenAnswer(call -> {
            service.schedule(key);
            return null;
        }).thenReturn(null);

        service.schedule(key);
        service.schedule(key);
        assertThat(queue).hasSize(1);
        queue.remove().run();
        assertThat(queue).hasSize(1);
        queue.remove().run();
        assertThat(queue).isEmpty();
        verify(store, times(2)).pending(key, 8);
    }

    @Test
    void rejectionDoesNotBlockFutureUpdates() {
        var key = new ConversationKey("user", "chat");
        var store = mock(SummaryStore.class);
        var executor = mock(org.springframework.core.task.TaskExecutor.class);
        doThrow(new RejectedExecutionException()).doAnswer(invocation -> {
            invocation.getArgument(0, Runnable.class).run();
            return null;
        }).when(executor).execute(any());
        var service = new SummaryMemoryService(store, mock(LLMService.class),
                new HeuristicTokenCounterService(), executor, 100, 8);
        service.schedule(key);
        service.schedule(key);
        verify(store).pending(key, 8);
    }
}
