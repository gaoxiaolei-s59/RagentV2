package org.puregxl.ragent.bootstrap.knowledge;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.puregxl.ragent.framework.config.DataBaseConfiguration;
import org.puregxl.ragent.framework.context.UserContext;
import org.puregxl.ragent.framework.context.UserInfoDTO;
import org.puregxl.ragent.framework.exception.ClientException;
import org.puregxl.ragent.framework.retrieval.RetrievalService;
import org.puregxl.ragent.framework.retrieval.model.RetrievalMode;
import org.puregxl.ragent.framework.retrieval.model.RetrievalRequest;
import org.puregxl.ragent.infra.embedding.EmbeddingService;
import org.puregxl.ragent.infra.token.HeuristicTokenCounterService;
import org.puregxl.ragent.rag.knowledge.config.ChunkWorkerConfiguration;
import org.puregxl.ragent.rag.knowledge.config.KnowledgeDataSourceConfiguration;
import org.puregxl.ragent.rag.knowledge.controller.KnowledgeChunkController;
import org.puregxl.ragent.rag.knowledge.dto.request.*;
import org.puregxl.ragent.rag.knowledge.dto.response.ChunkPageResponse;
import org.puregxl.ragent.rag.knowledge.dto.response.ChunkResponse;
import org.puregxl.ragent.rag.knowledge.entity.*;
import org.puregxl.ragent.rag.knowledge.enums.ChunkMessageStatus;
import org.puregxl.ragent.rag.knowledge.enums.ChunkStage;
import org.puregxl.ragent.rag.knowledge.enums.ChunkTaskStatus;
import org.puregxl.ragent.rag.knowledge.enums.DocumentProcessStatus;
import org.puregxl.ragent.rag.knowledge.mapper.*;
import org.puregxl.ragent.rag.knowledge.mq.ChunkEmbeddingListener;
import org.puregxl.ragent.rag.knowledge.mq.ChunkMessageSender;
import org.puregxl.ragent.rag.knowledge.mq.ChunkPreviewListener;
import org.puregxl.ragent.rag.rag.core.retrieval.RetrievalConfiguration;
import org.puregxl.ragent.rag.knowledge.mq.ChunkTaskMessage;
import org.puregxl.ragent.rag.knowledge.service.KnowledgeChunkService;
import org.puregxl.ragent.rag.knowledge.service.impl.*;
import org.puregxl.ragent.rag.knowledge.storage.DocumentStorage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.*;
import org.springframework.messaging.Message;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 发布跨事务，必须在可丢弃且已执行 001、004、005 和 007 的测试库运行。 */
@SpringJUnitConfig(classes = {KnowledgeDataSourceConfiguration.class, DataBaseConfiguration.class,
        KnowledgeChunkPgsqlIntegrationTest.Config.class}, initializers = ConfigDataApplicationContextInitializer.class)
@ActiveProfiles("pgsql")
@EnabledIfSystemProperty(named = "chunk.pgsql.test", matches = "true")
class KnowledgeChunkPgsqlIntegrationTest {
    @Configuration(proxyBeanMethods = false)
    @ComponentScan("org.puregxl.ragent.rag.knowledge.ingestion")
    @Import({ChunkWorkerConfiguration.class, KnowledgeChunkServiceImpl.class, ChunkPublisher.class, ChunkAccess.class,
            ChunkPreviewWorker.class, ChunkEmbeddingWorker.class, ChunkTaskDispatcher.class, ChunkMessageSender.class,
            ChunkPreviewListener.class, ChunkEmbeddingListener.class, RetrievalConfiguration.class})
    static class Config {
        @Bean EmbeddingService embeddings() { return mock(EmbeddingService.class); }
        @Bean RocketMQTemplate template() { return mock(RocketMQTemplate.class); }
        @Bean DocumentStorage storage() { return mock(DocumentStorage.class); }
        @Bean HeuristicTokenCounterService tokens() { return new HeuristicTokenCounterService(); }
    }

    @Autowired KnowledgeBaseMapper bases;
    @Autowired KnowledgeDocumentMapper documents;
    @Autowired KnowledgeChunkTaskMapper tasks;
    @Autowired KnowledgeChunkPreviewMapper drafts;
    @Autowired KnowledgeChunkService service;
    @Autowired RetrievalService retrieval;
    @Autowired ChunkPublisher publisher;
    @Autowired RocketMQTemplate template;
    @Autowired PlatformTransactionManager transactions;
    @Autowired ChunkPreviewListener listener;
    private final List<ChunkTaskMessage> sent = new CopyOnWriteArrayList<>();
    @Autowired ChunkEmbeddingListener embeddingListener;
    @Autowired ChunkTaskDispatcher dispatcher;
    @Autowired ThreadPoolTaskExecutor chunkMessageExecutor;
    @Autowired EmbeddingService embeddings;
    @Autowired DocumentStorage storage;
    private Long kb;
    private Long doc;
    private String path;

    @BeforeEach
    void setup() throws Exception {
        reset(template, embeddings);
        // 只替代 Broker。发送线程必须能从独立连接读到任务，且不占用业务事务。
        doAnswer(call -> {
            Message<?> message = call.getArgument(1);
            ChunkTaskMessage body = (ChunkTaskMessage) message.getPayload();
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(tasks.selectById(body.getTaskId()).getMessageStatus()).isEqualTo(ChunkMessageStatus.SENDING);
            sent.add(body);
            SendResult result = new SendResult();
            result.setSendStatus(SendStatus.SEND_OK);
            return result;
        }).when(template).syncSend(anyString(), any(Message.class));
        when(embeddings.embedBatch(anyList(), eq("qwen3-vl-embedding-8b"))).thenAnswer(call ->
                Collections.nCopies(((List<?>) call.getArgument(0)).size(), Collections.nCopies(4096, 0.25f)));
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

    @AfterEach void clear() {
        UserContext.removeUserContext();
        // 补偿会扫描整个测试 schema，避免本例遗留的排队任务被下一个用例接管。
        if (doc != null) {
            tasks.delete(Wrappers.<KnowledgeChunkTask>lambdaQuery().eq(KnowledgeChunkTask::getDocumentId, doc));
        }
    }

    private ChunkTaskMessage latest(Long id) {
        await().pollInterval(Duration.ofMillis(15)).atMost(Duration.ofSeconds(4)).until(() ->
                tasks.selectById(id).getMessageStatus() == ChunkMessageStatus.SENT);
        return sent.stream().filter(message -> message.getTaskId().equals(id))
                .reduce((first, second) -> second).orElseThrow();
    }

    private void expireDelivery(Long id) {
        tasks.update(null, Wrappers.<KnowledgeChunkTask>lambdaUpdate()
                .eq(KnowledgeChunkTask::getId, id)
                .set(KnowledgeChunkTask::getNextRetryTime, Instant.now().minusSeconds(1)));
    }

    @Test void sendsOrdinaryMessageAfterCommit() {
        Long id = new TransactionTemplate(transactions).execute(status -> {
            Long created = Long.valueOf(service.preview(kb, doc, new ChunkPreviewRequest()).getTaskId());
            assertThat(tasks.selectById(created).getMessageStatus()).isEqualTo(ChunkMessageStatus.PENDING);
            verifyNoInteractions(template);
            return created;
        });
        assertThat(latest(id)).isEqualTo(new ChunkTaskMessage(id, ChunkStage.PREVIEW, 0));
        verify(template).syncSend(eq("RagentChunkPreviewNormal"), any(Message.class));
        assertThat(tasks.selectById(id).getLeaseUntil()).isNull();
        assertThat(tasks.selectById(id).getNextRetryTime()).isAfter(Instant.now());
    }

    @Test
    @DirtiesContext
    void missedAfterCommitDispatchIsRecoveredFromTaskAlone() {
        // 模拟应用关闭，提交成功后线程池拒绝新任务。扫描时没有请求上下文或本地事件。
        chunkMessageExecutor.shutdown();
        Long id = Long.valueOf(service.preview(kb, doc, new ChunkPreviewRequest()).getTaskId());
        UserContext.removeUserContext();
        verifyNoInteractions(template);
        assertThat(tasks.selectById(id).getMessageStatus()).isEqualTo(ChunkMessageStatus.PENDING);
        dispatcher.dispatch();
        listener.onMessage(latest(id));
        assertThat(tasks.selectById(id).getStatus()).isEqualTo(ChunkTaskStatus.PREVIEW);
    }

    @Test void rollbackDoesNotSendOrChangeDocument() {
        Long id = preview();
        DocumentProcessStatus before = documents.selectById(doc).getProcessStatus();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            service.confirm(kb, doc, id);
            assertThat(tasks.selectById(id).getStatus()).isEqualTo(ChunkTaskStatus.PENDING);
            status.setRollbackOnly();
        });
        assertThat(tasks.selectById(id).getStatus()).isEqualTo(ChunkTaskStatus.PREVIEW);
        assertThat(documents.selectById(doc).getProcessStatus()).isEqualTo(before);
        verify(template, after(100).never()).syncSend(eq("RagentChunkEmbeddingNormal"), any(Message.class));
    }

    @Test void routesByStageAndIgnoresDuplicateRequestsAndWrongTopic() {
        Long id = Long.valueOf(service.preview(kb, doc, new ChunkPreviewRequest()).getTaskId());
        service.preview(kb, doc, new ChunkPreviewRequest());
        ChunkTaskMessage preview = latest(id);
        embeddingListener.onMessage(preview);
        assertThat(tasks.selectById(id).getStatus()).isEqualTo(ChunkTaskStatus.QUEUED);
        listener.onMessage(preview);
        service.confirm(kb, doc, id);
        service.confirm(kb, doc, id);
        ChunkTaskMessage embedding = latest(id);
        assertThat(embedding).isEqualTo(new ChunkTaskMessage(id, ChunkStage.EMBEDDING, 1));
        listener.onMessage(embedding);
        assertThat(tasks.selectById(id).getStatus()).isEqualTo(ChunkTaskStatus.PENDING);
        embeddingListener.onMessage(embedding);
        assertThat(tasks.selectById(id).getStatus()).isEqualTo(ChunkTaskStatus.READY);
        verify(template).syncSend(eq("RagentChunkPreviewNormal"), any(Message.class));
        verify(template).syncSend(eq("RagentChunkEmbeddingNormal"), any(Message.class));
    }

    @Test void concurrentCompensationAndImmediateDispatchOnlySendOncePerWindow() {
        Long id = Long.valueOf(service.preview(kb, doc, new ChunkPreviewRequest()).getTaskId());
        dispatcher.dispatch();
        ChunkTaskMessage original = latest(id);
        expireDelivery(id);
        CompletableFuture.allOf(CompletableFuture.runAsync(dispatcher::dispatch),
                CompletableFuture.runAsync(dispatcher::dispatch)).join();
        assertThat(sent).filteredOn(message -> message.getTaskId().equals(id)).hasSize(2);
        listener.onMessage(latest(id));
        listener.onMessage(original);
        verify(storage, times(1)).openStream("test/" + kb);
    }

    @Test void crashDuringSendRecoversAndRejectsLateSenderAndLateAck() {
        Long id = Long.valueOf(service.preview(kb, doc, new ChunkPreviewRequest()).getTaskId());
        ChunkTaskMessage msg = latest(id);
        expireDelivery(id);
        Instant now = Instant.now();
        assertThat(tasks.claimSending(msg, "old", now, now.plusSeconds(30))).isOne();
        expireDelivery(id);
        assertThat(tasks.claimSending(msg, "new", now, now.plusSeconds(30))).isOne();
        assertThat(tasks.markSent(msg, "old", now)).isZero();
        assertThat(tasks.markSendFailure(msg, "old", now)).isZero();
        listener.onMessage(msg);
        assertThat(tasks.markSent(msg, "new", now)).isZero();
        assertThat(tasks.selectById(id).getStatus()).isEqualTo(ChunkTaskStatus.PREVIEW);
        assertThat(tasks.selectById(id).getNextRetryTime()).isNull();
    }

    @Test void unavailableBrokerAcceptsRequestAndCompensatesAfterRecovery() {
        SendResult timeout = new SendResult();
        timeout.setSendStatus(SendStatus.FLUSH_DISK_TIMEOUT);
        doThrow(new IllegalStateException("broker offline")).doReturn(timeout).doAnswer(call -> {
            Message<?> message = call.getArgument(1);
            sent.add((ChunkTaskMessage) message.getPayload());
            SendResult result = new SendResult();
            result.setSendStatus(SendStatus.SEND_OK);
            return result;
        }).when(template).syncSend(anyString(), any(Message.class));
        Long id = Long.valueOf(service.preview(kb, doc, new ChunkPreviewRequest()).getTaskId());
        await().until(() -> tasks.selectById(id).getSendFailures() == 1);
        assertThat(tasks.selectById(id).getMessageStatus()).isEqualTo(ChunkMessageStatus.PENDING);
        assertThat(tasks.selectById(id).getStatus()).isEqualTo(ChunkTaskStatus.QUEUED);
        dispatcher.dispatch();
        assertThat(tasks.selectById(id).getSendFailures()).isOne();
        expireDelivery(id);
        dispatcher.dispatch();
        assertThat(tasks.selectById(id).getSendFailures()).isEqualTo(2);
        expireDelivery(id);
        dispatcher.dispatch();
        listener.onMessage(latest(id));
        assertThat(tasks.selectById(id).getStatus()).isEqualTo(ChunkTaskStatus.PREVIEW);
    }

    private Long preview() {
        Long id = Long.valueOf(service.preview(kb, doc, new ChunkPreviewRequest()).getTaskId());
        listener.onMessage(latest(id));
        assertThat(service.task(kb, doc, id).getStatus()).isEqualTo(ChunkTaskStatus.PREVIEW);
        return id;
    }

    @Test void batchQueriesRespectCursorAndOnlyLoadVectorsForPublication() {
        Long id = preview();
        preview(); // 相同文档的另一份快照不能混入本次结果。
        service.confirm(kb, doc, id);
        embeddingListener.onMessage(latest(id));

        List<KnowledgeChunkPreview> first = drafts.selectEmbeddingBatch(id, 0, 1);
        assertThat(first).singleElement().satisfies(row -> {
            assertThat(row.getId()).isNotNull();
            assertThat(row.getChunkNo()).isEqualTo(1);
            assertThat(row.getContent()).contains("张三");
            assertThat(row.getEmbedding()).isNull();
            assertThat(row.getMetadata()).isNull();
        });
        assertThat(drafts.selectEmbeddingBatch(id, 1, 16))
                .extracting(KnowledgeChunkPreview::getChunkNo).containsExactly(2);
        assertThat(drafts.selectPublishBatch(id, 1, 200)).singleElement().satisfies(row -> {
            assertThat(row.getChunkNo()).isEqualTo(2);
            assertThat(row.getContent()).contains("李四");
            assertThat(row.getContentHash()).hasSize(64);
            assertThat(row.getMetadata()).containsEntry("startRow", 3L);
            assertThat(row.getEmbedding()).hasSize(4096);
        });
        assertThat(drafts.selectPublishBatch(id, 2, 200)).isEmpty();
    }

    @Test void retrievalSeesOnlyCommittedBatchAcrossPreviewAndRepublication() {
        UserContext.setUserContext(UserInfoDTO.builder().userId("alice").role("admin").build());
        RetrievalRequest query = RetrievalRequest.builder().userId("alice")
                .knowledgeBaseIds(List.of(kb)).query("张三几岁？").build();
        Long first = preview();
        assertThat(retrieval.retrieve(query).getHits()).isEmpty();
        verifyNoInteractions(embeddings);
        service.confirm(kb, doc, first);
        embeddingListener.onMessage(latest(first));
        when(embeddings.embed(query.getQuery(), "qwen3-vl-embedding-8b"))
                .thenReturn(Collections.nCopies(4096, 0.25f));
        Long next = preview();
        service.confirm(kb, doc, next);
        assertPublishedBatch(query, first);
        embeddingListener.onMessage(latest(next));
        assertPublishedBatch(query, next);
    }

    private void assertPublishedBatch(RetrievalRequest query, Long batch) {
        query.setMode(RetrievalMode.VECTOR);
        assertThat(retrieval.retrieve(query).getHits()).hasSize(2)
                .allMatch(hit -> batch.toString().equals(hit.getBatchId()));
        query.setMode(RetrievalMode.HYBRID);
        assertThat(retrieval.retrieve(query).getHits()).hasSize(2)
                .allMatch(hit -> batch.toString().equals(hit.getBatchId()))
                .anyMatch(hit -> hit.getKeywordRank() != null && hit.getVectorRank() != null);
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
                .andExpect(jsonPath("$.data.status").value("QUEUED"))
                .andExpect(jsonPath("$.data.total").value(0));
        verify(storage, never()).openStream("test/" + kb);
        Long id = preview();
        mvc.perform(get(path + "/preview/" + id))
                .andExpect(jsonPath("$.data.records[0].heading").value("Redis > 持久化 > RDB"));
        assertThat(tasks.selectById(id).getStrategy().name()).isEqualTo("AUTO");
        service.confirm(kb, doc, id);
        embeddingListener.onMessage(latest(id));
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
        CompletableFuture.allOf(CompletableFuture.runAsync(() -> embeddingListener.onMessage(latest(id))),
                CompletableFuture.runAsync(() -> embeddingListener.onMessage(latest(id)))).join();
        assertThat(service.confirm(kb, doc, id).getStatus()).isEqualTo(ChunkTaskStatus.READY);
        ChunkPageResponse page = service.page(kb, doc, new ChunkPageRequest());
        assertThat(page.getTotal()).isEqualTo(2);
        ChunkResponse first = page.getRecords().get(0);
        assertThat(first.getContent()).contains("张三");
        assertThat(service.detail(kb, doc, Long.valueOf(first.getId())).getContentHash()).hasSize(64);
        assertThatThrownBy(() -> service.confirm(kb, doc, stale)).isInstanceOf(ClientException.class);
        verify(storage, times(2)).openStream("test/" + kb);
    }

    @Test void duplicateMessagesAndFailedVectorBatchResumeAtCommittedBoundary() throws Exception {
        KnowledgeDocument file = documents.selectById(doc);
        byte[] bytes = ("姓名,年龄\n" + "张三,28\n".repeat(17)).getBytes(StandardCharsets.UTF_8);
        file.setSha256(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)));
        documents.updateById(file);
        when(storage.openStream(file.getStorageKey())).thenAnswer(call -> new ByteArrayInputStream(bytes));
        String id = service.preview(kb, doc, new ChunkPreviewRequest()).getTaskId();
        assertThat(service.preview(kb, doc, new ChunkPreviewRequest()).getTaskId()).isEqualTo(id);
        Long taskId = Long.valueOf(id);
        assertThatThrownBy(() -> service.confirm(kb, doc, taskId)).isInstanceOf(ClientException.class);
        ChunkTaskMessage event = latest(taskId);
        CompletableFuture.allOf(CompletableFuture.runAsync(() -> listener.onMessage(event)),
                CompletableFuture.runAsync(() -> listener.onMessage(event))).join();
        verify(storage, times(1)).openStream(file.getStorageKey());
        verifyNoInteractions(embeddings);
        service.confirm(kb, doc, taskId);
        listener.onMessage(event);
        verifyNoInteractions(embeddings);
        doReturn(List.of(List.of(0.1f))).doReturn(List.of(Collections.nCopies(4096, 0.4f)))
                .when(embeddings).embedBatch(argThat(list -> list.size() == 1), anyString());
        embeddingListener.onMessage(latest(taskId));
        assertThat(service.task(kb, doc, taskId).getStatus()).isEqualTo(ChunkTaskStatus.FAILED);
        assertThat(service.task(kb, doc, taskId).getEmbedded()).isEqualTo(16);
        assertThat(service.page(kb, doc, new ChunkPageRequest()).getTotal()).isZero();
        service.retry(kb, doc, taskId);
        embeddingListener.onMessage(latest(taskId));
        assertThat(service.task(kb, doc, taskId).getProgress()).isEqualTo(100);
        assertThat(service.task(kb, doc, taskId).getPublished()).isEqualTo(17);
        verify(embeddings, times(1)).embedBatch(argThat(list -> list.size() == 16), anyString());
        verify(embeddings, times(2)).embedBatch(argThat(list -> list.size() == 1), anyString());
        assertThat(bases.selectById(kb).getEmbeddingDimension()).isEqualTo(4096);
    }

    @Test void sendExhaustionFailsEmbeddingAndManualRetryResetsDelivery() {
        Long id = preview();
        doThrow(new IllegalStateException("broker offline")).when(template)
                .syncSend(eq("RagentChunkEmbeddingNormal"), any(Message.class));
        service.confirm(kb, doc, id);
        await().until(() -> tasks.selectById(id).getSendFailures() == 1);
        for (int i = 1; i < 5; i++) {
            assertThat(tasks.selectById(id).getNextRetryTime()).isAfter(Instant.now());
            expireDelivery(id);
            dispatcher.dispatch();
        }
        KnowledgeChunkTask failed = tasks.selectById(id);
        assertThat(failed.getMessageStatus()).isEqualTo(ChunkMessageStatus.FAILED);
        assertThat(failed.getStatus()).isEqualTo(ChunkTaskStatus.FAILED);
        assertThat(failed.getNextRetryTime()).isNull();
        assertThat(documents.selectById(doc).getProcessStatus()).isEqualTo(DocumentProcessStatus.FAILED);
        SendResult result = new SendResult();
        result.setSendStatus(SendStatus.SEND_OK);
        doReturn(result).when(template).syncSend(anyString(), any(Message.class));
        service.retry(kb, doc, id);
        await().until(() -> tasks.selectById(id).getMessageStatus() == ChunkMessageStatus.SENT);
        embeddingListener.onMessage(new ChunkTaskMessage(id, ChunkStage.EMBEDDING, failed.getAttempt()));
        assertThat(tasks.selectById(id).getStatus()).isEqualTo(ChunkTaskStatus.PENDING);
        assertThat(tasks.selectById(id).getSendFailures()).isZero();
        embeddingListener.onMessage(new ChunkTaskMessage(id, ChunkStage.EMBEDDING, failed.getAttempt() + 1));
        assertThat(tasks.selectById(id).getStatus()).isEqualTo(ChunkTaskStatus.READY);
    }

    @Test void splitFailureKeepsDocumentAndDoesNotAllowPublishing() {
        when(storage.openStream("test/" + kb)).thenThrow(new IllegalStateException("offline"));
        Long id = Long.valueOf(service.preview(kb, doc, new ChunkPreviewRequest()).getTaskId());
        listener.onMessage(latest(id));
        assertThat(service.task(kb, doc, id).getStatus()).isEqualTo(ChunkTaskStatus.SPLIT_FAILED);
        assertThatThrownBy(() -> service.confirm(kb, doc, id)).isInstanceOf(ClientException.class);
        assertThatThrownBy(() -> service.retry(kb, doc, id)).isInstanceOf(ClientException.class);
        verifyNoInteractions(embeddings);
    }

    @Test void isolatesUsersAndExpiresOnlyUnconfirmedPreviews() {
        Long id = preview();
        UserContext.setUserContext(UserInfoDTO.builder().userId("bob").build());
        assertThatThrownBy(() -> service.confirm(kb, doc, id)).isInstanceOf(ClientException.class);
        UserContext.setUserContext(UserInfoDTO.builder().userId("alice").build());
        // 只调整快照有效期，不能用旧实体覆盖并发写入的投递状态。
        tasks.update(null, Wrappers.<KnowledgeChunkTask>lambdaUpdate()
                .eq(KnowledgeChunkTask::getId, id)
                .set(KnowledgeChunkTask::getExpiresAt, Instant.now().minusSeconds(60)));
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
                .andExpect(jsonPath("$.data.status").value("QUEUED"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String previewId = com.google.gson.JsonParser.parseString(json).getAsJsonObject()
                .getAsJsonObject("data").get("taskId").getAsString();
        listener.onMessage(latest(Long.valueOf(previewId)));
        service.confirm(kb, doc, Long.valueOf(previewId));
        CompletableFuture.runAsync(() -> embeddingListener.onMessage(latest(Long.valueOf(previewId))));
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(tasks.selectById(Long.valueOf(previewId)).getStatus()).isEqualTo(ChunkTaskStatus.READY));
        mvc.perform(get(path + "/tasks/" + previewId)).andExpect(jsonPath("$.data.published").value(2));
        mvc.perform(get(path)).andExpect(jsonPath("$.data.records[0].batchId").value(previewId))
                .andExpect(jsonPath("$.data.records[0].vectorStatus").value("READY"));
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
        // 只调整快照有效期，不能用旧实体覆盖并发写入的投递状态。
        tasks.update(null, Wrappers.<KnowledgeChunkTask>lambdaUpdate()
                .eq(KnowledgeChunkTask::getId, id)
                .set(KnowledgeChunkTask::getExpiresAt, Instant.now().minusSeconds(60)));
        publisher.cleanup();
        embeddingListener.onMessage(latest(id));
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
        embeddingListener.onMessage(latest(first));
        Long next = preview();
        service.confirm(kb, doc, next);
        // 模拟发布时缺少第二条预览。此时旧版已执行逻辑删除，新版已插入第一条。
        drafts.delete(Wrappers.<KnowledgeChunkPreview>lambdaQuery().eq(KnowledgeChunkPreview::getTaskId, next)
                .eq(KnowledgeChunkPreview::getChunkNo, 2));
        embeddingListener.onMessage(latest(next));
        assertThat(tasks.selectById(next).getStatus()).isEqualTo(ChunkTaskStatus.FAILED);
        List<ChunkResponse> records = service.page(kb, doc, new ChunkPageRequest()).getRecords();
        assertThat(records).hasSize(2).allMatch(row -> first.toString().equals(row.getBatchId()));
    }

    @Test void retriesAfterFailureAndReclaimsExpiredLease() {
        Long first = preview();
        service.confirm(kb, doc, first);
        embeddingListener.onMessage(latest(first));
        Long next = preview();
        service.confirm(kb, doc, next);
        KnowledgeDocument file = documents.selectById(doc);
        file.setEnabled(false);
        documents.updateById(file);
        embeddingListener.onMessage(latest(next));
        assertThat(tasks.selectById(next).getStatus()).isEqualTo(ChunkTaskStatus.FAILED);
        file.setEnabled(true);
        documents.updateById(file);
        assertThat(service.page(kb, doc, new ChunkPageRequest()).getRecords().get(0).getBatchId())
                .isEqualTo(first.toString());
        service.retry(kb, doc, next);
        ChunkTaskMessage oldEvent = latest(next);
        KnowledgeChunkTask task = tasks.selectById(next);
        task.setAttempt(oldEvent.getAttempt() + 1);
        task.setStatus(ChunkTaskStatus.PROCESSING);
        task.setLeaseUntil(Instant.now().minusSeconds(1));
        tasks.updateById(task);
        dispatcher.dispatch();
        assertThat(latest(next)).isNotEqualTo(oldEvent);
        embeddingListener.onMessage(latest(next));
        assertThat(tasks.selectById(next).getStatus()).isEqualTo(ChunkTaskStatus.READY);
        assertThat(service.page(kb, doc, new ChunkPageRequest()).getRecords().get(0).getBatchId())
                .isEqualTo(next.toString());
    }
}
