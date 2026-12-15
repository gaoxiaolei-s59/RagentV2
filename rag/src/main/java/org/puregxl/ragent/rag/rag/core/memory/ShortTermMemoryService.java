package org.puregxl.ragent.rag.rag.core.memory;

import lombok.extern.slf4j.Slf4j;
import org.puregxl.ragent.framework.convention.ChatMessage;
import org.puregxl.ragent.infra.token.TokenCounterService;
import org.puregxl.ragent.rag.conversation.ConversationStore;
import org.puregxl.ragent.rag.conversation.dto.response.ChatTurnResponse;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;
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
    public List<ChatMessage> load(ConversationKey key, long currentSequence) {
        if (currentSequence <= 1 || maxRounds == 0 || maxTokens == 0) {
            return List.of();
        }
        long started = System.nanoTime();
        var history = new ArrayDeque<ChatMessage>();
        int remaining = maxTokens;
        // 最新轮优先，超预算时整轮截断，头插恢复原始问答顺序。
        for (ChatTurnResponse turn : store.recent(key, currentSequence, maxRounds)) {
            Integer questionTokens = counter.countTokens(turn.getQuestion());
            Integer answerTokens = counter.countTokens(turn.getAnswer());
            // 超出预算时舍弃这一轮及更早的记录，后续可在此处接入摘要记忆。
            if (questionTokens == null || answerTokens == null || (long) questionTokens + answerTokens > remaining) {
                break;
            }
            remaining -= questionTokens + answerTokens;
            history.addFirst(ChatMessage.assistant(turn.getAnswer()));
            history.addFirst(ChatMessage.user(turn.getQuestion()));
        }
        log.debug("短期记忆加载 sequence={} rounds={} tokens={} elapsedMs={}", currentSequence, history.size() / 2,
                maxTokens - remaining, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        return List.copyOf(history);
    }
}
