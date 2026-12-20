package org.puregxl.ragent.bootstrap.knowledge;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.puregxl.ragent.framework.config.DataBaseConfiguration;
import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.framework.context.UserInfoDTO;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.infra.token.HeuristicTokenCounterService;
import org.puregxl.ragent.rag.knowledge.config.ChunkWorkerConfiguration;
import org.puregxl.ragent.rag.knowledge.config.KnowledgeDataSourceConfiguration;
import org.puregxl.ragent.rag.knowledge.controller.KnowledgeChunkController;
import org.puregxl.ragent.rag.knowledge.dto.request.*;
import org.puregxl.ragent.rag.knowledge.dto.response.ChunkPageResponse;
import org.puregxl.ragent.rag.knowledge.dto.response.ChunkResponse;
import org.puregxl.ragent.rag.knowledge.entity.*;
import org.puregxl.ragent.rag.knowledge.enums.ChunkTaskStatus;
import org.puregxl.ragent.rag.knowledge.mapper.*;
import org.puregxl.ragent.rag.knowledge.service.KnowledgeChunkService;
import org.puregxl.ragent.rag.knowledge.service.impl.*;
import org.puregxl.ragent.rag.knowledge.storage.DocumentStorage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.*;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 发布跨事务，必须在可丢弃且已执行 001 和 004 的测试库运行。 */
@SpringJUnitConfig(classes = {KnowledgeDataSourceConfiguration.class, DataBaseConfiguration.class,
        KnowledgeChunkPgsqlIntegrationTest.Config.class}, initializers = ConfigDataApplicationContextInitializer.class)
@ActiveProfiles("pgsql")
@EnabledIfSystemProperty(named = "chunk.pgsql.test", matches = "true")
class KnowledgeChunkPgsqlIntegrationTest {
    @Configuration(proxyBeanMethods = false)
    @ComponentScan("org.puregxl.ragent.rag.knowledge.ingestion")
    @Import({ChunkWorkerConfiguration.class, KnowledgeChunkServiceImpl.class, ChunkPublisher.class, ChunkAccess.class})
    static class Config {
        @Bean DocumentStorage storage() { return mock(DocumentStorage.class); }
        @Bean HeuristicTokenCounterService tokens() { return new HeuristicTokenCounterService(); }
    }

    @Autowired KnowledgeBaseMapper bases;
    @Autowired KnowledgeDocumentMapper documents;
    @Autowired KnowledgeChunkTaskMapper tasks;
    @Autowired KnowledgeChunkPreviewMapper drafts;
    @Autowired KnowledgeChunkService service;
    @Autowired ChunkPublisher publisher;
    @Autowired ChunkWorkerConfiguration worker;
    @Autowired DocumentStorage storage;
    private Long kb;
    private Long doc;
    private String path;

    @BeforeEach
    void setup() throws Exception {
        UserContext.setUserContext(UserInfoDTO.builder().userId("alice").build());
        KnowledgeBase base = new KnowledgeBase();
        base.setName("切片测试");
        bases.insert(base);
        kb = base.getId();
        KnowledgeDocument file = new KnowledgeDocument();
        file.setKnowledgeBaseId(kb);
        file.setName("test");
        file.setOriginalFilename("test.csv");
        file.setFileExtension("csv");
        file.setContentType("text/csv");
        file.setFileSize(50L);
        file.setStorageKey("test/" + kb);
        file.setSha256(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest("姓名,年龄\n张三,28\n李四,30".getBytes(StandardCharsets.UTF_8))));
        file.setChunkSize(14);
        file.setChunkOverlap(2);
        documents.insert(file);
        doc = file.getId();
        path = "/knowledge-base/" + kb + "/docs/" + doc + "/chunks";
        when(storage.openStream(file.getStorageKey())).thenAnswer(call ->
                new ByteArrayInputStream("姓名,年龄\n张三,28\n李四,30".getBytes(StandardCharsets.UTF_8)));
    }

    @AfterEach void clear() { UserContext.removeUserContext(); }

    private Long preview() {
        return Long.valueOf(service.preview(kb, doc, new ChunkPreviewRequest()).getPreviewId());
    }

    @Test void autoKeepsChapterPathsFromHttpPreviewThroughPublication() throws Exception {
        KnowledgeDocument file = documents.selectById(doc);
        byte[] bytes = "# Redis\n## 持久化\n### RDB\n快照".getBytes(StandardCharsets.UTF_8);
        file.setFileExtension("md");
        file.setOriginalFilename("test.md");
        file.setContentType("text/markdown");
        file.setSha256(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(bytes)));
        file.setFileSize((long) bytes.length);
        documents.updateById(file);
        when(storage.openStream(file.getStorageKey())).thenAnswer(call -> new ByteArrayInputStream(bytes));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new KnowledgeChunkController(service)).build();
        mvc.perform(post(path + "/preview").contentType("application/json").content("{\"strategy\":\"AUTO\"}"))
                .andExpect(jsonPath("$.data.strategy").value("AUTO"))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.records[0].heading").value("Redis > 持久化 > RDB"));
        Long id = preview();
        assertThat(tasks.selectById(id).getStrategy().name()).isEqualTo("AUTO");
        service.confirm(kb, doc, id);
        publisher.run(id);
        assertThat(service.page(kb, doc, new ChunkPageRequest()).getRecords()).singleElement()
                .satisfies(chunk -> assertThat(chunk.getHeading()).isEqualTo("Redis > 持久化 > RDB"));
    }

    @Test void previewDoesNotPublishAndConcurrentConfirmationPublishesOnce() throws Exception {
        Long id = preview();
        Long stale = preview();
        assertThat(service.page(kb, doc, new ChunkPageRequest()).getTotal()).isZero();
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new KnowledgeChunkController(service)).build();
        mvc.perform(get(path + "/preview/" + id).param("pageSize", "1").param("pageNum", "2"))
                .andExpect(jsonPath("$.data.records[0].metadata.startRow").value(3));
        mvc.perform(post(path + "/confirm").contentType("application/json").content("{\"previewId\":\"" + id + "\"}"))
                .andExpect(jsonPath("$.data.taskId").value(id.toString()));
        assertThat(service.confirm(kb, doc, id).getStatus()).isEqualTo(ChunkTaskStatus.PENDING);
        assertThatThrownBy(() -> service.confirm(kb, doc, stale)).isInstanceOf(ClientException.class);
        CompletableFuture.allOf(CompletableFuture.runAsync(() -> publisher.run(id)),
                CompletableFuture.runAsync(() -> publisher.run(id))).join();
        assertThat(service.confirm(kb, doc, id).getStatus()).isEqualTo(ChunkTaskStatus.READY);
        ChunkPageResponse page = service.page(kb, doc, new ChunkPageRequest());
        assertThat(page.getTotal()).isEqualTo(2);
        ChunkResponse first = page.getRecords().get(0);
        assertThat(first.getContent()).contains("张三");
        assertThat(service.detail(kb, doc, Long.valueOf(first.getId())).getContentHash()).hasSize(64);
        assertThatThrownBy(() -> service.confirm(kb, doc, stale)).isInstanceOf(ClientException.class);
        verify(storage, times(2)).openStream("test/" + kb);
    }

    @Test void isolatesUsersAndExpiresOnlyUnconfirmedPreviews() {
        Long id = preview();
        UserContext.setUserContext(UserInfoDTO.builder().userId("bob").build());
        assertThatThrownBy(() -> service.confirm(kb, doc, id)).isInstanceOf(ClientException.class);
        UserContext.setUserContext(UserInfoDTO.builder().userId("alice").build());
        KnowledgeChunkTask task = tasks.selectById(id);
        task.setExpiresAt(Instant.now().minusSeconds(60));
        tasks.updateById(task);
        assertThatThrownBy(() -> service.confirm(kb, doc, id)).isInstanceOf(ClientException.class);
        publisher.cleanup();
        assertThat(tasks.selectById(id)).isNull();
    }

    @Test
    @DirtiesContext
    void dispatchesConfirmedTaskAsynchronouslyAndServesPublishedPages() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new KnowledgeChunkController(service)).build();
        String json = mvc.perform(post(path + "/preview").contentType("application/json")
                        .content("{\"strategy\":\"TABLE\",\"chunkSize\":14,\"chunkOverlap\":1}"))
                .andExpect(jsonPath("$.data.total").value(2))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String previewId = com.google.gson.JsonParser.parseString(json).getAsJsonObject()
                .getAsJsonObject("data").get("previewId").getAsString();
        service.confirm(kb, doc, Long.valueOf(previewId));
        worker.start();
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(tasks.selectById(Long.valueOf(previewId)).getStatus()).isEqualTo(ChunkTaskStatus.READY));
        mvc.perform(get(path + "/tasks/" + previewId)).andExpect(jsonPath("$.data.published").value(2));
        mvc.perform(get(path)).andExpect(jsonPath("$.data.records[0].batchId").value(previewId))
                .andExpect(jsonPath("$.data.records[0].vectorStatus").value("PENDING"));
        verify(storage, times(1)).openStream("test/" + kb);
    }

    @Test void publishesThreeBatchesAndCleansOnlyExpiredPreviewRows() throws Exception {
        KnowledgeDocument file = documents.selectById(doc);
        byte[] bytes = ("姓名,年龄\n" + "张三,28\n".repeat(401)).getBytes(StandardCharsets.UTF_8);
        file.setSha256(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(bytes)));
        file.setFileSize((long) bytes.length);
        documents.updateById(file);
        when(storage.openStream(file.getStorageKey())).thenAnswer(call -> new ByteArrayInputStream(bytes));
        Long id = preview();
        service.confirm(kb, doc, id);
        KnowledgeChunkTask task = tasks.selectById(id);
        task.setExpiresAt(Instant.now().minusSeconds(60));
        tasks.updateById(task);
        publisher.cleanup();
        publisher.run(id);
        publisher.cleanup();
        assertThat(service.task(kb, doc, id).getPublished()).isEqualTo(401);
        assertThat(drafts.selectCount(Wrappers.<KnowledgeChunkPreview>lambdaQuery()
                .eq(KnowledgeChunkPreview::getTaskId, id))).isZero();
        ChunkPageRequest request = new ChunkPageRequest();
        request.setPageNum(41);
        ChunkPageResponse last = service.page(kb, doc, request);
        assertThat(last.getTotal()).isEqualTo(401);
        assertThat(last.getRecords()).hasSize(1);
        assertThat(last.getRecords().get(0).getChunkNo()).isEqualTo(401);
        assertThat(last.getRecords().get(0).getMetadata()).containsEntry("startRow", 402L);
    }

    @Test void rollbackPreservesOldBatchWhenSnapshotIsIncomplete() {
        Long first = preview();
        service.confirm(kb, doc, first);
        publisher.run(first);
        Long next = preview();
        service.confirm(kb, doc, next);
        // 模拟发布时缺少第二条预览。此时旧版已执行逻辑删除，新版已插入第一条。
        drafts.delete(Wrappers.<KnowledgeChunkPreview>lambdaQuery().eq(KnowledgeChunkPreview::getTaskId, next)
                .eq(KnowledgeChunkPreview::getChunkNo, 2));
        publisher.run(next);
        assertThat(tasks.selectById(next).getStatus()).isEqualTo(ChunkTaskStatus.FAILED);
        List<ChunkResponse> records = service.page(kb, doc, new ChunkPageRequest()).getRecords();
        assertThat(records).hasSize(2).allMatch(row -> first.toString().equals(row.getBatchId()));
    }

    @Test void retriesAfterFailureAndReclaimsExpiredLease() {
        Long first = preview();
        service.confirm(kb, doc, first);
        publisher.run(first);
        Long next = preview();
        service.confirm(kb, doc, next);
        KnowledgeDocument file = documents.selectById(doc);
        file.setEnabled(false);
        documents.updateById(file);
        publisher.run(next);
        assertThat(tasks.selectById(next).getStatus()).isEqualTo(ChunkTaskStatus.FAILED);
        file.setEnabled(true);
        documents.updateById(file);
        assertThat(service.page(kb, doc, new ChunkPageRequest()).getRecords().get(0).getBatchId())
                .isEqualTo(first.toString());
        service.retry(kb, doc, next);
        KnowledgeChunkTask task = tasks.selectById(next);
        task.setStatus(ChunkTaskStatus.PROCESSING);
        task.setLeaseUntil(Instant.now().minusSeconds(1));
        tasks.updateById(task);
        assertThat(publisher.pending()).contains(next);
        publisher.run(next);
        assertThat(tasks.selectById(next).getStatus()).isEqualTo(ChunkTaskStatus.READY);
        assertThat(service.page(kb, doc, new ChunkPageRequest()).getRecords().get(0).getBatchId())
                .isEqualTo(next.toString());
    }
}
