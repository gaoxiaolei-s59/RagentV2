package org.puregxl.ragent.rag.conversation.memory;

import lombok.extern.slf4j.Slf4j;
import org.puregxl.ragent.framework.convention.ChatMessage;
import org.puregxl.ragent.infra.token.TokenCounterService;
import org.puregxl.ragent.rag.conversation.ConversationStore;
import org.puregxl.ragent.rag.conversation.ConversationStore.Key;
import org.puregxl.ragent.rag.conversation.ConversationStore.Turn;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class ShortTermMemoryService implements MemoryService {
    private final ConversationStore store;
    private final TokenCounterService counter;
    private final int maxRounds;
    private final int maxTokens;

    public ShortTermMemoryService(ConversationStore store, TokenCounterService counter,
                                  @Value("${rag.memory.short-term.max-rounds:6}") int maxRounds,
                                  @Value("${rag.memory.short-term.max-tokens:3000}") int maxTokens) {
        if (maxRounds < 0 || maxTokens < 0) {
            throw new IllegalArgumentException("短期记忆轮数和 Token 预算不能为负数");
        }
        this.store = store;
        this.counter = counter;
        this.maxRounds = maxRounds;
        this.maxTokens = maxTokens;
    }

    @Override
    public List<ChatMessage> load(Key key, long currentSequence) {
        if (currentSequence <= 1 || maxRounds == 0 || maxTokens == 0) {
            return List.of();
        }
        long started = System.nanoTime();
        var history = new ArrayDeque<ChatMessage>();
        int remaining = maxTokens;
        // 最新轮优先，超预算时整轮截断，头插恢复原始问答顺序。
        for (Turn turn : store.recent(key, currentSequence, maxRounds)) {
            Integer questionTokens = counter.countTokens(turn.question());
            Integer answerTokens = counter.countTokens(turn.answer());
            if (questionTokens == null || answerTokens == null || (long) questionTokens + answerTokens > remaining) {
                break;
            }
            remaining -= questionTokens + answerTokens;
            history.addFirst(ChatMessage.assistant(turn.answer()));
            history.addFirst(ChatMessage.user(turn.question()));
        }
        log.debug("短期记忆加载 sequence={} rounds={} tokens={} elapsedMs={}", currentSequence, history.size() / 2,
                maxTokens - remaining, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        return List.copyOf(history);
    }
}
