package org.puregxl.ragent.bootstrap.conversation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.puregxl.ragent.framework.config.DataBaseConfiguration;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.rag.conversation.ConversationStore;
import org.puregxl.ragent.rag.conversation.ConversationStore.Key;
import org.puregxl.ragent.rag.conversation.ConversationStore.Paging;
import org.puregxl.ragent.rag.conversation.ConversationStore.Status;
import org.puregxl.ragent.rag.conversation.PostgresConversationStore;
import org.puregxl.ragent.rag.knowledge.config.KnowledgeDataSourceConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringJUnitConfig(classes = {KnowledgeDataSourceConfiguration.class, DataBaseConfiguration.class,
        PostgresConversationStore.class}, initializers = ConfigDataApplicationContextInitializer.class)
@ActiveProfiles("pgsql")
@Transactional
@EnabledIfSystemProperty(named = "memory.pgsql.test", matches = "true")
class ConversationPgsqlIntegrationTest {

    @Autowired DataSource source;
    @Autowired ConversationStore store;

    @Test
    void verifiesMigrationAndStoreInIsolatedSchema() {
        JdbcTemplate jdbc = new JdbcTemplate(source);
        String schema = "memory_test_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("CREATE SCHEMA " + schema);
        jdbc.execute("SET LOCAL search_path TO " + schema);
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo(schema);
        script("create");
        script("create");
        var key = new Key("user:1", "conv");
        var other = new Key("user:2", "conv");
        var page = new Paging(1, 10);
        store.create(key, "新会话");
        store.rename(key, "已改名");
        assertThat(store.list(key.ownerId(), page).records().get(0).title()).isEqualTo("已改名");
        assertThat(store.list(other.ownerId(), page).total()).isZero();
        assertThat(store.begin(key, "one", "trace1", "第一问")).isOne();
        assertThat(store.begin(key, "two", "trace2", "第二问")).isEqualTo(2);
        store.finish(key, "two", "一半", Status.CANCELLED);
        store.finish(key, "two", "迟到", Status.COMPLETED);
        store.finish(key, "one", "第一答", Status.COMPLETED);
        assertThat(store.recent(key, 3, 6)).extracting(ConversationStore.Turn::answer).containsExactly("第一答");
        assertThat(store.history(key, new Paging(2, 1)).records().get(0).sequence()).isOne();
        assertThat(store.recent(other, 3, 6)).isEmpty();
        assertThatThrownBy(() -> store.history(other, page)).isInstanceOf(ClientException.class);
        assertThatThrownBy(() -> store.delete(other)).isInstanceOf(ClientException.class);
        script("verify");
        store.delete(key);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM rag_chat_turn", Long.class)).isZero();
        assertThat(store.begin(key, "new", "trace3", "新问题")).isOne();
        // 由 Spring 回滚本次事务创建的 schema、表和测试数据。
    }

    private void script(String operation) {
        var resource = new ClassPathResource("db/pgsql/002_" + operation + "_conversation.sql");
        new ResourceDatabasePopulator(resource).execute(source);
    }
}
