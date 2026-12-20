package org.puregxl.ragent.bootstrap.conversation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.rag.conversation.dto.request.ConversationPageRequest;
import org.puregxl.ragent.rag.conversation.dto.response.ChatTurnResponse;
import org.puregxl.ragent.rag.conversation.enums.ChatTurnStatus;
import org.puregxl.ragent.rag.conversation.mapper.ChatTurnMapper;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfSystemProperty(named = "memory.pgsql.test", matches = "true")
class ConversationPgsqlIntegrationTest extends ConversationPgsqlTestSupport {

    @Autowired ChatTurnMapper turns;

    @Test
    void duplicateCreationCannotTakeOverOrInvalidateTheExistingConversation() {
        ConversationKey key = new ConversationKey("1", "shared");
        ConversationKey other = new ConversationKey("2", "shared");
        store.create(key, "原会话");
        assertThatThrownBy(() -> store.create(other, "另一个会话")).isInstanceOf(ClientException.class);
        assertThat(store.begin(key, "one", "trace", "第一问")).isOne();
        assertThat(store.list(key.getOwnerId(), new ConversationPageRequest(1, 1)).getRecords().get(0).getTitle()).isEqualTo("原会话");
    }

    @Test
    void anotherOwnerCannotReadWriteOrDeleteTurns() {
        ConversationKey key = new ConversationKey("1", "shared");
        ConversationKey other = new ConversationKey("2", "shared");
        store.begin(key, "one", "trace", "第一问");
        store.finish(other, "one", "越权回答", ChatTurnStatus.COMPLETED);
        assertThat(store.history(key, new ConversationPageRequest(1, 1)).getRecords().get(0).getStatus()).isEqualTo(ChatTurnStatus.GENERATING);
        store.finish(key, "one", "第一答", ChatTurnStatus.COMPLETED);
        assertThat(store.recent(other, 2, 6)).isEmpty();
        assertThatThrownBy(() -> store.rename(other, "改名")).isInstanceOf(ClientException.class);
        assertThatThrownBy(() -> store.delete(other)).isInstanceOf(ClientException.class);
        assertThatThrownBy(() -> store.begin(other, "bad", "trace", "问题")).isInstanceOf(ClientException.class);
        assertThatThrownBy(() -> store.history(other, new ConversationPageRequest(1, 1))).isInstanceOf(ClientException.class);
    }

    @Test
    void recentUsesStrictSequenceBoundaryAndLimitsCompletedTurns() {
        ConversationKey key = new ConversationKey("1", "window");
        for (int i = 1; i <= 4; i++) {
            assertThat(store.begin(key, "task" + i, "trace" + i, "问题" + i)).isEqualTo(i);
            store.finish(key, "task" + i, "回答" + i, ChatTurnStatus.COMPLETED);
        }
        assertThat(store.recent(key, 4, 2)).extracting(ChatTurnResponse::getSequence).containsExactly(3L, 2L);
        assertThat(store.recent(key, 4, 0)).isEmpty();
    }

    @Test
    void verifiesMigrationAndStoreInIsolatedSchema() {
        ConversationKey key = new ConversationKey("1", "conv");
        ConversationKey other = new ConversationKey("2", "conv");
        ConversationPageRequest page = new ConversationPageRequest(1, 10);
        store.create(key, "新会话");
        store.rename(key, "已改名");
        assertThat(store.list(key.getOwnerId(), page).getRecords().get(0).getTitle()).isEqualTo("已改名");
        assertThat(store.list(other.getOwnerId(), page).getTotal()).isZero();
        assertThat(store.begin(key, "one", "trace1", "第一问")).isOne();
        assertThat(store.begin(key, "two", "trace2", "第二问")).isEqualTo(2);
        store.finish(key, "two", "一半", ChatTurnStatus.CANCELLED);
        store.finish(key, "two", "迟到", ChatTurnStatus.COMPLETED);
        store.finish(key, "one", "第一答", ChatTurnStatus.COMPLETED);
        assertThat(store.recent(key, 3, 6)).extracting(ChatTurnResponse::getAnswer).containsExactly("第一答");
        assertThat(store.history(key, new ConversationPageRequest(2, 1)).getRecords().get(0).getSequence()).isOne();
        assertThat(store.history(key, page).getTotal()).isEqualTo(2);
        assertThat(store.history(key, page).getRecords().get(0).getAnswer()).isEqualTo("一半");
        script("verify");
        store.delete(key);
        assertThat(turns.selectCount(null)).isZero();
        assertThat(store.begin(key, "new", "trace3", "新问题")).isOne();
        store.finish(key, "new", "", ChatTurnStatus.COMPLETED);
        assertThat(store.recent(key, 2, 6)).isEmpty();
        // 由 Spring 回滚本次事务创建的 schema、表和测试数据。
    }
}
