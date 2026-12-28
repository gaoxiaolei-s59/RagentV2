package org.puregxl.ragent.bootstrap.conversation;

import org.junit.jupiter.api.BeforeEach;
import org.puregxl.ragent.framework.config.DataBaseConfiguration;
import org.puregxl.ragent.rag.conversation.ConversationStore;
import org.puregxl.ragent.rag.conversation.PostgresConversationStore;
import org.puregxl.ragent.rag.conversation.config.ConversationMapperConfiguration;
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

/** 每个测试在独立的 PostgreSQL schema 中运行，测试事务回滚时一并移除表和数据。 */
@SpringJUnitConfig(classes = {KnowledgeDataSourceConfiguration.class, DataBaseConfiguration.class,
        ConversationMapperConfiguration.class, PostgresConversationStore.class},
        initializers = ConfigDataApplicationContextInitializer.class)
@ActiveProfiles("pgsql")
@Transactional
public abstract class ConversationPgsqlTestSupport {

    @Autowired DataSource source;
    @Autowired protected ConversationStore store;

    @BeforeEach
    protected void createIsolatedSchema() {
        JdbcTemplate jdbc = new JdbcTemplate(source);
        String schema = "memory_test_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("CREATE SCHEMA " + schema);
        jdbc.execute("SET LOCAL search_path TO " + schema);
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo(schema);
        script("create");
        script("create");
        new ResourceDatabasePopulator(new ClassPathResource("db/pgsql/009_chat_citations.sql")).execute(source);
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo(schema);
    }

    protected void script(String operation) {
        ClassPathResource resource = new ClassPathResource("db/pgsql/002_" + operation + "_conversation.sql");
        new ResourceDatabasePopulator(resource).execute(source);
    }
}
