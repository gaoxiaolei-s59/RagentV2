package org.puregxl.ragent.rag.rag.core.memory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.puregxl.ragent.bootstrap.conversation.ConversationPgsqlTestSupport;
import org.puregxl.ragent.framework.convention.ChatMessage;
import org.puregxl.ragent.infra.token.HeuristicTokenCounterService;
import org.puregxl.ragent.rag.conversation.dto.response.ChatTurnResponse;
import org.puregxl.ragent.rag.conversation.enums.ChatTurnStatus;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfSystemProperty(named = "memory.pgsql.test", matches = "true")
class ShortTermMemoryTest extends ConversationPgsqlTestSupport {
    private final ConversationKey key = new ConversationKey("1", "chat");

    @Test
    void limitsWholePairsByBothBudgetsAndKeepsChronologicalOrder() {
        for (String value : new String[]{"甲", "乙", "丙", "丁"}) {
            store.begin(key, value, "trace", value);
            store.finish(key, value, "答", ChatTurnStatus.COMPLETED);
        }
        HeuristicTokenCounterService counter = new HeuristicTokenCounterService();
        ShortTermMemoryService rounds = new ShortTermMemoryService(store, counter, 2, 100);
        ShortTermMemoryService tokens = new ShortTermMemoryService(store, counter, 6, 5);
        assertThat(rounds.load(key, 5)).extracting(ChatMessage::getContent).containsExactly("丙", "答", "丁", "答");
        assertThat(tokens.load(key, 5)).isEqualTo(rounds.load(key, 5));
        assertThat(tokens.load(key, 3)).extracting(ChatMessage::getContent).containsExactly("甲", "答", "乙", "答");
        assertThat(new ShortTermMemoryService(store, counter, 6, 1).load(key, 5)).isEmpty();
    }

    @Test
    void outOfOrderCallbacksAndLateWritesCannotCrossTurnsOrReviveDeletedHistory() {
        store.begin(key, "first", "trace", "第一问");
        store.begin(key, "second", "trace", "第二问");
        store.finish(key, "second", "第二答", ChatTurnStatus.COMPLETED);
        assertThat(store.recent(key, 2, 6)).isEmpty();
        store.finish(key, "first", "第一答", ChatTurnStatus.COMPLETED);
        assertThat(store.recent(key, 3, 6)).extracting(ChatTurnResponse::getAnswer)
                .containsExactly("第二答", "第一答");
        store.delete(key);
        store.begin(key, "third", "trace", "新问");
        store.finish(key, "first", "迟到", ChatTurnStatus.COMPLETED);
        assertThat(store.recent(key, 4, 6)).isEmpty();
    }
}
