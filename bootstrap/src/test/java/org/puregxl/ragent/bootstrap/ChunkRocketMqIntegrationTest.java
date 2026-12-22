package org.puregxl.ragent.bootstrap;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.framework.context.UserInfoDTO;
import org.puregxl.ragent.rag.knowledge.dto.request.*;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeBase;
import org.puregxl.ragent.rag.knowledge.enums.ChunkTaskStatus;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeBaseMapper;
import org.puregxl.ragent.rag.knowledge.service.*;
import org.puregxl.ragent.rag.knowledge.storage.DocumentStorage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;

/** 真实 Starter 收发与 pgvector 发布。仅允许显式指定的临时库，文件和硅基流动使用本地替身。 */
@EnabledIfSystemProperty(named = "chunk.mq.test", matches = "true")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(properties = {"knowledge.chunk.preview-topic=RagentChunkPreviewNormalIT",
        "knowledge.chunk.embedding-topic=RagentChunkEmbeddingNormalIT",
        "knowledge.chunk.preview-consumer-group=ragent-preview-normal-it",
        "knowledge.chunk.embedding-consumer-group=ragent-embedding-normal-it",
        "rocketmq.producer.group=ragent-chunk-normal-it-producer"})
class ChunkRocketMqIntegrationTest {
    private static final LocalModelServer SERVER = new LocalModelServer();

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry props) {
        String url = System.getProperty("spring.datasource.url");
        if (url == null || !url.contains("currentSchema=chunk_mq_")) {
            throw new IllegalStateException("请提供隔离测试 schema");
        }
        props.add("ai.providers.siliconflow.url", SERVER::baseUrl);
        props.add("ai.providers.siliconflow.api-key", () -> "local-test-key");
    }

    @AfterAll static void shutdown() { SERVER.close(); }
    @AfterEach void clear() { UserContext.removeUserContext(); }

    @Autowired KnowledgeBaseMapper bases;
    @Autowired KnowledgeDocumentService documents;
    @Autowired KnowledgeChunkService service;
    @Autowired DataSource dataSource;
    @MockitoBean DocumentStorage storage;

    @Test void consumesBothStagesAndPersistsQwenVectors() {
        UserContext.setUserContext(UserInfoDTO.builder().userId("test").build());
        KnowledgeBase base = new KnowledgeBase();
        base.setName("消息队列联调");
        bases.insert(base);
        Long kb = base.getId();
        byte[] bytes = "# 预约\n每天开放\n# 退订\n提前取消".getBytes(StandardCharsets.UTF_8);
        when(storage.openStream(anyString())).thenAnswer(call -> new ByteArrayInputStream(bytes));
        Long doc = Long.valueOf(documents.uploadKnowledgeDocument(kb, new KnowledgeDocumentUploadRequest(),
                new MockMultipartFile("file", "guide.md", "text/markdown", bytes)).getId());
        Long task = Long.valueOf(service.preview(kb, doc, new ChunkPreviewRequest()).getTaskId());
        await().pollInSameThread().atMost(Duration.ofSeconds(40)).until(() -> service.task(kb, doc, task).getStatus() == ChunkTaskStatus.PREVIEW);
        assertThat(SERVER.received()).isEmpty();
        service.confirm(kb, doc, task);
        await().pollInSameThread().atMost(Duration.ofSeconds(40)).until(() -> service.task(kb, doc, task).getStatus() == ChunkTaskStatus.READY);
        assertThat(SERVER.received()).singleElement().satisfies(request -> {
            assertThat(request.path()).isEqualTo("/v1/embeddings");
            assertThat(request.body().get("model").getAsString()).isEqualTo("Qwen/Qwen3-VL-Embedding-8B");
            assertThat(request.body().has("dimensions")).isFalse();
            assertThat(request.body().getAsJsonArray("input")).hasSize(2);
        });
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM knowledge_chunk_task WHERE id=? AND attempt=2 AND message_status='SENT' "
                        + "AND send_token IS NULL AND next_retry_time IS NULL AND lease_until IS NULL",
                Integer.class, task)).isOne();
        assertThat(jdbc.queryForList(
                "SELECT (embedding::real[])[1] FROM knowledge_chunk WHERE batch_id=? ORDER BY chunk_no",
                Float.class, task)).containsExactly(0.25f, 1.25f);
        assertThat(jdbc.queryForList(
                "SELECT vector_dims(embedding) FROM knowledge_chunk WHERE batch_id=? AND vector_status='READY'",
                Integer.class, task)).containsExactly(4096, 4096);
    }
}
