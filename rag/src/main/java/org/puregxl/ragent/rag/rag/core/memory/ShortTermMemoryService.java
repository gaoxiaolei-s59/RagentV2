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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Slf4j
@Service
public class ShortTermMemoryService {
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

    public List<ChatMessage> load(ConversationKey key, long currentSequence) {
        return loadAfter(key, currentSequence, 0);
    }

    /** 已摘要的轮次不再以原文注入，即使短期窗口随后扩大。 */
    List<ChatMessage> loadAfter(ConversationKey key, long currentSequence, long coveredThrough) {
        List<ChatMessage> messages = new ArrayList<>();
        for (ChatTurnResponse turn : window(key, currentSequence)) {
            if (turn.getSequence() > coveredThrough) {
                messages.add(ChatMessage.user(turn.getQuestion()));
                messages.add(ChatMessage.assistant(turn.getAnswer()));
            }
        }
        return messages;
    }

    /** 加载和摘要共用同一套窗口计算，避免仅按轮数截断时遗漏超出 Token 预算的历史。 */
    public List<ChatTurnResponse> window(ConversationKey key, long currentSequence) {
        if (currentSequence <= 1 || maxRounds == 0 || maxTokens == 0) {
            return List.of();
        }
        long started = System.nanoTime();
        ArrayDeque<ChatTurnResponse> history = new ArrayDeque<>();
        int remaining = maxTokens;
        // 最新轮优先，超预算时整轮截断，头插恢复原始问答顺序。
        for (ChatTurnResponse turn : store.recent(key, currentSequence, maxRounds)) {
            Integer questionTokens = counter.countTokens(turn.getQuestion());
            Integer answerTokens = counter.countTokens(turn.getAnswer());
            // 放不下的整轮及更早的记录交给摘要服务。
            if (questionTokens == null || answerTokens == null || (long) questionTokens + answerTokens > remaining) {
                break;
            }
            remaining -= questionTokens + answerTokens;
            history.addFirst(turn);
        }
        log.debug("短期记忆加载 sequence={} rounds={} tokens={} elapsedMs={}", currentSequence, history.size(),
                maxTokens - remaining, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        return List.copyOf(history);
    }
}
