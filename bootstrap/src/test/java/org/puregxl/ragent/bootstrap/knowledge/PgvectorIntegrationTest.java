package org.puregxl.ragent.bootstrap.knowledge;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.puregxl.ragent.rag.knowledge.config.KnowledgeDataSourceConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.Transactional;
import org.puregxl.ragent.framework.config.DataBaseConfiguration;
import javax.sql.DataSource;
import static org.assertj.core.api.Assertions.assertThat;

/** 验证已安装的 pgvector 可建索引并检索；仅创建事务内临时表，不固定业务向量维度。 */
@SpringJUnitConfig(classes = {KnowledgeDataSourceConfiguration.class, DataBaseConfiguration.class},
        initializers = ConfigDataApplicationContextInitializer.class)
@ActiveProfiles("pgsql")
@Transactional
@EnabledIfSystemProperty(named = "knowledge.pgsql.test", matches = "true")
class PgvectorIntegrationTest {
    @Autowired DataSource dataSource;

    @Test void supportsCosineSearchAndHnswIndex() {
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM pg_extension WHERE extname='vector'", Integer.class)).isEqualTo(1);
        jdbc.execute("CREATE TEMP TABLE vector_demo (id bigint PRIMARY KEY, embedding vector(3)) ON COMMIT DROP");
        jdbc.execute("INSERT INTO vector_demo VALUES (1,'[1,0,0]'), (2,'[0,1,0]')");
        jdbc.execute("CREATE INDEX vector_demo_hnsw ON vector_demo USING hnsw (embedding vector_cosine_ops)");
        assertThat(jdbc.queryForObject("SELECT id FROM vector_demo ORDER BY embedding <=> '[1,0,0]'::vector LIMIT 1", Long.class)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT '[1,0,0]'::vector <=> '[1,0,0]'::vector", Double.class)).isZero();
    }
}
