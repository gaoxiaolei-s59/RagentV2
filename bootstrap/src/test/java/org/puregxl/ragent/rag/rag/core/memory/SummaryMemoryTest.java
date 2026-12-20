package org.puregxl.ragent.rag.rag.core.memory;

import org.junit.jupiter.api.Test;
import org.puregxl.ragent.framework.convention.ChatMessage;
import org.puregxl.ragent.infra.chat.LLMService;
import org.puregxl.ragent.infra.token.HeuristicTokenCounterService;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;
import org.puregxl.ragent.rag.rag.core.memory.entity.ConversationSummary;
import org.puregxl.ragent.rag.rag.core.memory.summary.SummaryMemoryService;
import org.puregxl.ragent.rag.rag.core.memory.summary.SummaryStore;
import org.springframework.core.task.TaskExecutor;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class SummaryMemoryTest {

    @Test
    void loadsOnlyTheCurrentConversationsSummaryAndUncoveredTurns() {
        ConversationKey key = new ConversationKey("user", "first");
        ConversationKey other = new ConversationKey("user", "second");
        ShortTermMemoryService shortTerm = mock(ShortTermMemoryService.class);
        SummaryMemoryService summaries = mock(SummaryMemoryService.class);
        DefaultMemoryService memory = new DefaultMemoryService(shortTerm, summaries);
        ConversationSummary summary = new ConversationSummary();
        summary.setLastSeq(2L);
        summary.setSummary("已决定使用 PostgreSQL");
        when(summaries.load(key, 4)).thenReturn(summary);
        when(shortTerm.loadAfter(key, 4, 2)).thenReturn(List.of(
                ChatMessage.user("请记住我的职业是工程师"), ChatMessage.assistant("收到")));

        List<ChatMessage> messages = memory.load(key, 4);
        assertThat(messages).extracting(ChatMessage::getRole).containsExactly(
                ChatMessage.Role.SYSTEM, ChatMessage.Role.USER, ChatMessage.Role.USER, ChatMessage.Role.ASSISTANT);
        assertThat(messages.get(1).getContent()).isEqualTo("{\"summary\":\"已决定使用 PostgreSQL\"}");
        assertThat(memory.load(other, 1)).isEmpty();
        memory.onTurnCompleted(key);
        verify(summaries).schedule(key);
    }

    @Test
    void keepsRecentTurnsWhenSummaryIsUnavailable() {
        ConversationKey key = new ConversationKey("user", "chat");
        ShortTermMemoryService shortTerm = mock(ShortTermMemoryService.class);
        SummaryMemoryService summaries = mock(SummaryMemoryService.class);
        when(summaries.load(key, 2)).thenThrow(new IllegalStateException());
        List<ChatMessage> recent = List.of(ChatMessage.user("你好"), ChatMessage.assistant("你好"));
        when(shortTerm.loadAfter(key, 2, 0)).thenReturn(recent);
        assertThat(new DefaultMemoryService(shortTerm, summaries).load(key, 2)).isEqualTo(recent);
    }

    @Test
    void coalescesQueuedUpdatesAndReschedulesCompletionsDuringRefresh() {
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        ConversationKey key = new ConversationKey("user", "chat");
        SummaryStore store = mock(SummaryStore.class);
        SummaryMemoryService service = new SummaryMemoryService(store, mock(LLMService.class),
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
        ConversationKey key = new ConversationKey("user", "chat");
        SummaryStore store = mock(SummaryStore.class);
        TaskExecutor executor = mock(TaskExecutor.class);
        doThrow(new RejectedExecutionException()).doAnswer(invocation -> {
            invocation.getArgument(0, Runnable.class).run();
            return null;
        }).when(executor).execute(any());
        SummaryMemoryService service = new SummaryMemoryService(store, mock(LLMService.class),
                new HeuristicTokenCounterService(), executor, 100, 8);
        service.schedule(key);
        service.schedule(key);
        verify(store).pending(key, 8);
    }
}
