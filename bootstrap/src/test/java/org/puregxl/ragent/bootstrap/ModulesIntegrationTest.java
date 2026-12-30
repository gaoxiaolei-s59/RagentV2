package org.puregxl.ragent.bootstrap;

import cn.dev33.satoken.stp.StpUtil;
import com.google.gson.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.puregxl.ragent.agent.AgentRegistry;
import org.puregxl.ragent.framework.convention.ChatRequest;
import org.puregxl.ragent.framework.convention.RetrievedChunk;
import org.puregxl.ragent.framework.web.GlobalExceptionHandler;
import org.puregxl.ragent.infra.chat.*;
import org.puregxl.ragent.infra.config.AIModelProperties;
import org.puregxl.ragent.infra.embedding.EmbeddingService;
import org.puregxl.ragent.infra.model.ModelTarget;
import org.puregxl.ragent.infra.rerank.BaiLianRerankClient;
import org.puregxl.ragent.infra.rerank.RerankService;
import org.puregxl.ragent.infra.token.TokenCounterService;
import org.puregxl.ragent.rag.conversation.ConversationStore;
import org.puregxl.ragent.rag.conversation.PostgresConversationStore;
import org.puregxl.ragent.rag.conversation.enums.ChatTurnStatus;
import org.puregxl.ragent.rag.conversation.mapper.ChatTurnMapper;
import org.puregxl.ragent.rag.conversation.mapper.ConversationMapper;
import org.puregxl.ragent.rag.conversation.model.ConversationKey;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeBase;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeChunk;
import org.puregxl.ragent.rag.knowledge.entity.KnowledgeDocument;
import org.puregxl.ragent.rag.knowledge.enums.ChunkVectorStatus;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeChunkMapper;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeDocumentMapper;
import org.puregxl.ragent.rag.knowledge.mapper.KnowledgeBaseMapper;
import org.puregxl.ragent.rag.rag.core.memory.ShortTermMemoryService;
import org.puregxl.ragent.rag.rag.core.memory.entity.ConversationSummary;
import org.puregxl.ragent.rag.rag.core.memory.mapper.ConversationSummaryMapper;
import org.puregxl.ragent.rag.rag.core.memory.summary.SummaryMemoryService;
import org.puregxl.ragent.rag.rag.core.memory.summary.SummaryStore;
import org.puregxl.ragent.rag.rag.task.ChatTaskManager;
import org.puregxl.ragent.system.user.entity.UserDO;
import org.puregxl.ragent.system.user.mapper.UserMapper;
import org.puregxl.ragent.testfixture.TestErrorConfiguration;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 从测试消费者的真实 HTTP 入口验证 framework → infra → 模型 HTTP 协议整条链路。 */
@SpringBootTest(classes = BootstrapApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"knowledge.chunk.worker-enabled=false", "spring.main.banner-mode=off", "server.address=127.0.0.1", "ai.selection.failure-threshold=100",
        "logging.level.org.puregxl.ragent.infra.model.ModelRoutingExecutor=OFF",
        "logging.level.org.puregxl.ragent.framework.web.GlobalExceptionHandler=OFF"})
@org.springframework.context.annotation.Import(TestErrorConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ModulesIntegrationTest {
    private static final LocalModelServer MODEL = new LocalModelServer();
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    @LocalServerPort int port;
    @Autowired ApplicationContext context;
    @Autowired LLMService llm;
    @Autowired EmbeddingService embedding;
    @Autowired ChatTaskManager tasks;
    @Autowired UserMapper users;
    @Autowired ConversationStore store;
    @Autowired ConversationMapper conversations;
    @Autowired ConversationSummaryMapper summaries;
    @Autowired ChatTurnMapper turns;
    @Autowired TokenCounterService tokenCounter;
    private String token;

    /** 所有供应商地址指向测试服务器；测试专用占位 Key 不对应任何真实账号。 */
    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        // HTTP 测试跨线程提交事务。写入测试账号和聊天数据时只使用显式提供的独立库。
        String testUrl = System.getenv("RAG_TEST_PGSQL_URL");
        if (testUrl != null && !testUrl.isBlank()) {
            properties.add("spring.datasource.url", () -> testUrl);
        }
        for (String provider : List.of("ollama", "siliconflow")) {
            properties.add("ai.providers." + provider + ".url", MODEL::baseUrl);
            properties.add("ai.providers." + provider + ".api-key", () -> "local-test-key");
        }
        properties.add("ai.providers.ollama.endpoints.chat", () -> "/v1/chat/completions");
        properties.add("ai.providers.ollama.endpoints.embedding", () -> "/v1/embeddings");
        properties.add("ai.chat.default-model", () -> "primary");
        candidate(properties, "chat", 0, "primary", "ollama", "primary-model");
        properties.add("ai.chat.candidates[0].supports-thinking", () -> true);
        candidate(properties, "chat", 1, "backup", "ollama", "backup-model");
        properties.add("ai.embedding.default-model", () -> "embedding");
        candidate(properties, "embedding", 0, "embedding", "ollama", "embedding-model");
        candidate(properties, "embedding", 1, "qwen3-vl-embedding-8b", "ollama", "Qwen/Qwen3-VL-Embedding-8B");
    }

    private static void candidate(DynamicPropertyRegistry registry, String capability, int index,
                                  String id, String provider, String model) {
        String prefix = "ai." + capability + ".candidates[" + index + "].";
        registry.add(prefix + "id", () -> id);
        registry.add(prefix + "provider", () -> provider);
        registry.add(prefix + "model", () -> model);
    }

    @BeforeEach void clearRequests() { MODEL.clear(); }

    // 基础模型协议测试不读写业务数据，只需要一个通过拦截器的 Sa-Token 会话。
    private String authToken() {
        if (token == null) token = StpUtil.createLoginSession("protocol-" + UUID.randomUUID());
        return token;
    }

    @AfterEach void clearLogin() {
        if (token != null) StpUtil.logoutByTokenValue(token);
    }
    @AfterAll static void stopModelServer() { MODEL.close(); }

    @Test void assemblesBusinessModulesAndAutoConfiguredServices() {
        assertThat(context.getBeansOfType(AgentRegistry.class)).hasSize(1);
        assertThat(context.getBeansOfType(LLMService.class)).hasSize(1);
        assertThat(context.getBeansOfType(EmbeddingService.class)).hasSize(1);
        assertThat(context.getBeansOfType(RerankService.class)).hasSize(1);
        assertThat(context.getBeansOfType(GlobalExceptionHandler.class)).hasSize(1);
        assertThat(context.containsBean("sqlSessionFactory")).isTrue();
        assertThat(store).isInstanceOf(PostgresConversationStore.class);
    }

    @Test void chatUsesRealHttpClientAndUnifiedResult() throws Exception {
        JsonObject result = post("/api/rag/chat", "{\"text\":\"hello\"}");
        assertThat(result.get("code").getAsString()).isEqualTo("0");
        assertThat(result.get("data").getAsString()).isEqualTo("answer:hello");
        assertThat(MODEL.received()).hasSize(1);
        LocalModelServer.Received request = MODEL.received().get(0);
        assertThat(request.path()).isEqualTo("/v1/chat/completions");
        assertThat(request.body().get("model").getAsString()).isEqualTo("primary-model");
        assertThat(request.body().getAsJsonArray("messages").get(0).getAsJsonObject().get("role").getAsString())
            .isEqualTo("user");
    }

    @Test void chatFallsBackAfterUpstreamHttpFailure() throws Exception {
        JsonObject result = post("/api/rag/chat", "{\"text\":\"fallback\"}");
        assertThat(result.get("data").getAsString()).isEqualTo("answer:fallback");
        assertThat(MODEL.received().stream().map(r -> r.body().get("model").getAsString()).toList())
            .containsExactly("primary-model", "backup-model");
    }

    @Test void embeddingPassesThroughControllerAndParsesVector() throws Exception {
        JsonObject result = post("/api/rag/embedding", "{\"text\":\"文档片段\"}");
        assertThat(result.get("code").getAsString()).isEqualTo("0");
        assertThat(result.getAsJsonArray("data")).hasSize(3);
        assertThat(result.getAsJsonArray("data").get(1).getAsFloat()).isEqualTo(0.2f);
        assertThat(MODEL.received().get(0).body().getAsJsonArray("input").get(0).getAsString()).isEqualTo("文档片段");
    }

    @Test void batchEmbeddingUsesOneRequestForMultipleTexts() {
        assertThat(embedding.embedBatch(List.of("first", "second")))
            .containsExactly(List.of(0.1f, 0.2f, 0.3f), List.of(0.1f, 0.2f, 0.3f));
        assertThat(MODEL.received()).hasSize(1);
        assertThat(MODEL.received().get(0).body().getAsJsonArray("input")).hasSize(2);
    }

    @Test void bailianStillReadsNestedResults() {
        AIModelProperties.ProviderConfig provider = new AIModelProperties.ProviderConfig();
        provider.setUrl(MODEL.baseUrl());
        provider.setApiKey("local-test-key");
        provider.setEndpoints(Map.of("rerank", "/rerank"));
        AIModelProperties.ModelCandidate candidate = new AIModelProperties.ModelCandidate();
        candidate.setModel("rerank-model");
        List<RetrievedChunk> ranked = context.getBean(BaiLianRerankClient.class).rerank("问题", List.of(
                new RetrievedChunk("chunk-1", "doc-1", "片段一", null),
                new RetrievedChunk("chunk-2", "doc-2", "片段二", null)),
                1, new ModelTarget("rerank", candidate, provider));
        assertThat(ranked).extracting(RetrievedChunk::getDocId).containsExactly("doc-2");
        assertThat(MODEL.received().get(0).authorization()).isEqualTo("Bearer local-test-key");
    }

    @Test void rerankPreservesDocumentIdAndUsesProviderAuthentication() throws Exception {
        JsonObject result = post("/api/rag/rerank", """
            {"query":"问题","topN":1,"candidates":[
              {"id":"chunk-1","docId":"doc-1","text":"片段一"},
              {"id":"chunk-2","docId":"doc-2","text":"片段二"}]}
            """);
        assertThat(result.get("code").getAsString()).isEqualTo("0");
        assertThat(result.getAsJsonArray("data")).hasSize(1);
        JsonObject hit = result.getAsJsonArray("data").get(0).getAsJsonObject();
        assertThat(hit.get("id").getAsString()).isEqualTo("chunk-2");
        assertThat(hit.get("docId").getAsString()).isEqualTo("doc-2");
        assertThat(hit.get("score").getAsFloat()).isEqualTo(0.99f);
        assertThat(MODEL.received().get(0).authorization()).isEqualTo("Bearer local-test-key");
    }

    @Test void missingLoginRejectsChatBeforeOpeningTheStream() throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri("/rag/v3/chat?question=test"))
                .header("Accept", "text/event-stream").GET().build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("application/json");
        assertThat(response.body()).contains("未登录或登录已过期").doesNotContain("event:meta");
        assertThat(MODEL.received()).isEmpty();
    }

    /** 用两个真实数据库账号验证登录、会话隔离、短期记忆和停止任务。 */
    @Nested
    @EnabledIfEnvironmentVariable(named = "RAG_TEST_PGSQL_URL", matches = "jdbc:postgresql:.*")
    class LoggedInChat {
        private String other;
        private UserDO account;

        @BeforeEach void loginAccounts() throws Exception {
            account = newAccount();
            token = login(account);
            other = login(newAccount());
        }

        @AfterEach void clearOtherLogin() {
            if (other != null) StpUtil.logoutByTokenValue(other);
        }

        private UserDO newAccount() {
            return newAccount("user");
        }

        private UserDO newAccount(String role) {
            UserDO user = UserDO.builder().username("chat-" + UUID.randomUUID())
                    .password(UUID.randomUUID().toString()).role(role).build();
            users.insert(user);
            return user;
        }

        private String login(UserDO user) throws Exception {
            JsonObject body = new JsonObject();
            body.addProperty("userName", user.getUsername());
            body.addProperty("password", user.getPassword());
            HttpRequest request = HttpRequest.newBuilder(uri("/auth/login"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString())).build();
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            JsonObject result = JsonParser.parseString(response.body()).getAsJsonObject();
            assertThat(result.get("code").getAsString()).isEqualTo("0");
            return result.getAsJsonObject("data").get("token").getAsString();
        }

        @Test void hybridChatPersistsOnlyValidCitationsAndRechecksVisibility() throws Exception {
            KnowledgeBase base = new KnowledgeBase();
            base.setName("知识问答测试");
            base.setEmbeddingModelId("qwen3-vl-embedding-8b");
            base.setEmbeddingDimension(4096);
            context.getBean(KnowledgeBaseMapper.class).insert(base);
            KnowledgeDocument doc = new KnowledgeDocument();
            doc.setKnowledgeBaseId(base.getId());
            doc.setName("预约指南");
            doc.setOriginalFilename("guide.md");
            doc.setFileExtension("md");
            doc.setContentType("text/markdown");
            doc.setFileSize(40L);
            doc.setStorageKey("guide/" + base.getId());
            doc.setSha256("a".repeat(64));
            doc.setChunkSize(800);
            doc.setChunkOverlap(100);
            KnowledgeDocumentMapper docs = context.getBean(KnowledgeDocumentMapper.class);
            docs.insert(doc);
            KnowledgeChunk chunk = new KnowledgeChunk();
            chunk.setKnowledgeBaseId(base.getId());
            chunk.setDocumentId(doc.getId());
            chunk.setBatchId(555L);
            chunk.setChunkNo(1);
            chunk.setContent("reservation 讨论室容量为六人");
            chunk.setContentHash("b".repeat(64));
            chunk.setVectorStatus(ChunkVectorStatus.READY);
            float[] vector = new float[4096];
            Arrays.fill(vector, 0.25f);
            chunk.setEmbedding(vector);
            KnowledgeChunkMapper chunks = context.getBean(KnowledgeChunkMapper.class);
            chunks.insert(chunk);
            String admin = login(newAccount("admin"));
            String anotherAdmin = login(newAccount("admin"));
            try {
                String id = UUID.randomUUID().toString();
                String query = "question=reservation&conversationId=" + id + "&knowledgeBaseId=" + base.getId();
                HttpRequest denied = HttpRequest.newBuilder(uri("/rag/v3/chat?" + query))
                        .header("s-token", token).header("Accept", "text/event-stream").GET().build();
                assertThat(HTTP.send(denied, HttpResponse.BodyHandlers.ofString()).body()).contains("权限不足");
                HttpRequest invalid = HttpRequest.newBuilder(uri("/rag/v3/chat?question=test&knowledgeBaseId=0"))
                        .header("s-token", admin).header("Accept", "text/event-stream").GET().build();
                assertThat(HTTP.send(invalid, HttpResponse.BodyHandlers.ofString()).body()).contains("知识库 ID 无效");
                assertThat(conversations.selectById(id)).isNull();
                assertThat(MODEL.received()).isEmpty();
                String events = chatWith(admin, query);
                assertThat(events).contains("event:retrieval", "event:citation", "预约指南", "event:done")
                        .doesNotContain("[99]", "容量为六人", "event:error");
                assertThat(MODEL.received()).extracting(LocalModelServer.Received::path)
                        .containsExactly("/v1/embeddings", "/v1/rerank", "/v1/chat/completions");
                JsonObject rank = MODEL.received().get(1).body();
                assertThat(rank.get("model").getAsString()).isEqualTo("Qwen/Qwen3-Reranker-8B");
                assertThat(rank.get("query").getAsString()).isEqualTo("reservation");
                assertThat(rank.getAsJsonArray("documents").get(0).getAsString()).contains("容量为六人");
                assertThat(rank.get("top_n").getAsInt()).isOne();
                JsonArray messages = MODEL.received().get(2).body().getAsJsonArray("messages");
                assertThat(messages.toString()).contains("容量为六人");
                assertThat(messages.get(messages.size() - 1).getAsJsonObject().get("content").getAsString())
                        .isEqualTo("reservation");
                JsonObject turn = conversationRequest(admin, "GET", "/" + id + "/messages", null)
                        .getAsJsonObject("data").getAsJsonArray("records").get(0).getAsJsonObject();
                assertThat(turn.get("answer").getAsString()).isEqualTo("可坐六人[1]。");
                assertThat(turn.getAsJsonArray("citations")).hasSize(1);
                assertThat(turn.get("knowledgeBaseId").getAsString()).isEqualTo(base.getId().toString());
                String route = "/" + id + "/messages/" + turn.get("taskId").getAsString() + "/citations/1";
                assertThat(conversationRequest(admin, "GET", route, null).toString()).contains("容量为六人");
                assertThat(conversationRequest(anotherAdmin, "GET", route, null).toString()).doesNotContain("容量为六人");
                MODEL.clear();
                String followUp = chatWith(admin, query.replace("question=reservation", "question=capacity"));
                assertThat(followUp).contains("event:done", "\"rewritten\":true");
                assertThat(MODEL.received()).extracting(LocalModelServer.Received::path)
                        .containsExactly("/v1/chat/completions", "/v1/embeddings", "/v1/rerank", "/v1/chat/completions");
                assertThat(MODEL.received().get(0).body().toString()).contains("reservation", "capacity");
                assertThat(MODEL.received().get(1).body().get("input").toString()).contains("reservation capacity");
                assertThat(MODEL.received().get(2).body().get("query").getAsString()).isEqualTo("reservation capacity");
                JsonArray answer = MODEL.received().get(3).body().getAsJsonArray("messages");
                assertThat(answer.get(answer.size() - 1).getAsJsonObject().get("content").getAsString())
                        .isEqualTo("capacity");
                MODEL.clear();
                String refusal = chatWith(admin, "question=unrelated&knowledgeBaseId=" + base.getId());
                assertThat(refusal).contains("资料不足", "event:done", "\"selected\":0", "\"relevantCount\":0")
                        .doesNotContain("event:citation", "event:error");
                assertThat(MODEL.received()).extracting(LocalModelServer.Received::path)
                        .containsExactly("/v1/embeddings", "/v1/rerank");
                MODEL.clear();
                assertThat(chatWith(admin, "question=broken&knowledgeBaseId=" + base.getId()))
                        .contains("event:error", "精排失败").doesNotContain("资料不足", "event:done");
                assertThat(MODEL.received()).hasSize(2);
                chunk.setBatchId(556L);
                chunks.updateById(chunk);
                assertThat(conversationRequest(admin, "GET", route, null).toString()).contains("引用已失效");
                chunk.setBatchId(555L);
                chunks.updateById(chunk);
                docs.deleteById(doc.getId());
                assertThat(conversationRequest(admin, "GET", route, null).toString()).doesNotContain("容量为六人");
                MODEL.clear();
                String empty = chatWith(admin, "question=reservation&knowledgeBaseId=" + base.getId());
                assertThat(empty).contains("event:retrieval", "资料不足", "event:done").doesNotContain("event:citation");
                assertThat(MODEL.received()).hasSize(1);
                context.getBean(KnowledgeBaseMapper.class).deleteById(base.getId());
                assertThat(chatWith(admin, "question=reservation&knowledgeBaseId=" + base.getId()))
                        .contains("event:error", "知识库检索失败")
                        .doesNotContain("资料不足", "event:done");
                assertThat(MODEL.received()).hasSize(1);
            } finally {
                StpUtil.logoutByTokenValue(admin);
                StpUtil.logoutByTokenValue(anotherAdmin);
            }
        }

        @Test void retrievalRequiresAdminSessionBeforeReadingKnowledge() throws Exception {
            KnowledgeBase base = new KnowledgeBase();
            base.setName("检索权限验证");
            context.getBean(KnowledgeBaseMapper.class).insert(base);
            HttpRequest.Builder request = HttpRequest.newBuilder(uri("/knowledge-base/" + base.getId() + "/retrieve"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"query\":\"预约\"}"));
            assertThat(HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
            HttpResponse<String> denied = HTTP.send(request.setHeader("s-token", token).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(denied.body()).contains("权限不足").doesNotContain("\"hits\"");
            String admin = login(newAccount("admin"));
            try {
                assertThat(responseCode(request.setHeader("s-token", admin).build())).isEqualTo("0");
                assertThat(MODEL.received()).isEmpty();
            } finally {
                StpUtil.logoutByTokenValue(admin);
            }
        }

        @Test void reloginRestoresOnlyTheOwnersHistory() throws Exception {
            String id = conversationRequest(token, "POST", "", null).get("data").getAsString();
            assertThat(streamChat("question=remember&conversationId=" + id)).contains("event:done");
            // 会话与异步问答都使用登录时的原始用户 ID，重新登录无需转换归属标识。
            assertThat(conversations.selectById(id).getOwnerId()).isEqualTo(account.getId());
            HttpRequest logout = HttpRequest.newBuilder(uri("/auth/logout")).header("s-token", token)
                    .POST(HttpRequest.BodyPublishers.noBody()).build();
            assertThat(responseCode(logout)).isEqualTo("0");
            HttpRequest.Builder profile = HttpRequest.newBuilder(uri("/api/user")).header("s-token", token).GET();
            assertThat(HTTP.send(profile.build(), HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
            token = login(account);
            HttpResponse<String> info = HTTP.send(
                profile.setHeader("s-token", token).build(), HttpResponse.BodyHandlers.ofString());
            assertThat(info.body()).contains(account.getUsername());
            assertThat(conversationRequest(token, "GET", "/" + id + "/messages", null).toString()).contains("remember");
            assertThat(conversationRequest(other, "GET", "", null).getAsJsonObject("data").get("total").getAsInt()).isZero();
        }

        @Test void chatStreamsModelDeltasAndKeepsConversationId() throws Exception {
            String id = UUID.randomUUID().toString();
            String events = streamChat("question=stream&conversationId=" + id + "&deepThinking=true");
            assertThat(events).containsSubsequence("event:meta", "\"conversationId\":\"" + id + "\"",
                "event:thinking", "分析中", "event:content", "你好", "event:content", "，世界", "event:done")
                .contains("\"traceId\"").doesNotContain("event:error");
            assertThat(MODEL.received()).hasSize(1);
            JsonObject body = MODEL.received().get(0).body();
            assertThat(body.get("enable_thinking").getAsBoolean()).isTrue();
            assertThat(body.getAsJsonArray("messages").get(0).getAsJsonObject().get("content").getAsString())
                .isEqualTo("stream");
        }

        @Test void chatWorksWithoutOptionalParametersAndFallsBack() throws Exception {
            String events = streamChat("question=fallback");
            assertThat(events).containsSubsequence("event:meta", "\"conversationId\"", "event:content", "你好", "event:done")
                .doesNotContain("event:thinking", "event:error");
            assertThat(MODEL.received()).hasSize(2);
            assertThat(MODEL.received().get(1).body().has("enable_thinking")).isFalse();
        }

        @Test void exhaustedStreamEndsWithOneError() throws Exception {
            assertThat(streamChat("question=all-fail")).containsOnlyOnce("event:error")
                .doesNotContain("event:done", "模拟上游失败");
        }

        @Test void remembersOnlyCompletedTurnsWithinConversation() throws Exception {
            String first = streamChat("question=first&deepThinking=true");
            String meta = first.lines().filter(line -> line.startsWith("data:")).findFirst().orElseThrow();
            String id = JsonParser.parseString(meta.substring(5)).getAsJsonObject().get("conversationId").getAsString();
            assertThat(streamChat("question=all-fail&conversationId=" + id)).contains("event:error");
            assertThat(streamChat("question=followup&conversationId=" + id)).contains("event:done");
            List<LocalModelServer.Received> requests = MODEL.received();
            JsonArray messages = requests.get(requests.size() - 1).body().getAsJsonArray("messages");
            assertThat(messages).isEqualTo(JsonParser.parseString("""
                [{"role":"user","content":"first"},{"role":"assistant","content":"你好，世界"},{"role":"user","content":"followup"}]"""));
            JsonObject history = conversationRequest(token, "GET", "/" + id + "/messages", null).getAsJsonObject("data");
            assertThat(history.get("total").getAsInt()).isEqualTo(3);
            assertThat(history.getAsJsonArray("records").get(1).getAsJsonObject().get("status").getAsString())
                .isEqualTo("FAILED");
            assertThat(history.toString()).doesNotContain("分析中");
            assertThat(streamChat("question=new")).contains("event:done");
            assertThat(MODEL.received().get(requests.size()).body().getAsJsonArray("messages").size()).isOne();
        }

        @Test void rememberRequestStaysWithinItsConversation() throws Exception {
            String question = "请记住我的职业是后端工程师";
            String first = streamChat("question=" + URLEncoder.encode(question, StandardCharsets.UTF_8));
            assertThat(first).contains("event:done", "\"elapsedMs\"").doesNotContain("profileUpdate");
            assertThat(lastMessages().toString()).contains(question);
            assertThat(streamChat("question=new-chat")).contains("event:done");
            assertThat(lastMessages()).isEqualTo(JsonParser.parseString(
                    "[{\"role\":\"user\",\"content\":\"new-chat\"}]"));
        }

        @Test void summaryWaitsForEarlierTasksAndSkipsCancelledTurnsAndStaleVersions() {
            ConversationKey key = new ConversationKey(account.getId(), UUID.randomUUID().toString());
            ShortTermMemoryService shortTerm = new ShortTermMemoryService(store, tokenCounter, 1, 3000);
            SummaryStore summaryStore = new SummaryStore(conversations, turns, summaries, shortTerm);
            String first = UUID.randomUUID().toString();
            store.begin(key, first, "trace", "早期未完成的问题");
            saveTurn(key, "取消轮次", ChatTurnStatus.CANCELLED);
            saveTurn(key, "已完成的问题", ChatTurnStatus.COMPLETED);
            saveTurn(key, "最近一轮", ChatTurnStatus.COMPLETED);
            assertThat(summaryStore.pending(key, 8)).isNull();
            store.finish(key, first, "迟到回答", ChatTurnStatus.COMPLETED);
            SummaryStore.Batch batch = summaryStore.pending(key, 8);
            assertThat(batch.getTurns()).extracting(t -> t.getSeq()).containsExactly(1L, 3L);
            assertThat(summaryStore.save(batch, "第一次摘要")).isTrue();
            assertThat(summaryStore.save(batch, "迟到的旧版本")).isFalse();
            assertThat(summaryStore.find(new ConversationKey("someone-else", key.getConversationId()))).isNull();
            saveTurn(key, "下一轮", ChatTurnStatus.COMPLETED);
            SummaryStore.Batch delta = summaryStore.pending(key, 8);
            assertThat(delta.getTurns()).extracting(t -> t.getSeq()).containsExactly(4L);
            assertThat(summaryStore.save(delta, "增量摘要")).isTrue();
            assertThat(summaryStore.save(delta, "旧结果")).isFalse();
            assertThat(summaryStore.find(key).getSummary()).isEqualTo("增量摘要");
        }

        @Test void oversizedTurnUsesSummaryAndFailedCompressionLeavesCursorUnchanged() {
            ConversationKey key = new ConversationKey(account.getId(), UUID.randomUUID().toString());
            ShortTermMemoryService shortTerm = new ShortTermMemoryService(store, tokenCounter, 6, 1);
            SummaryStore summaryStore = new SummaryStore(conversations, turns, summaries, shortTerm);
            LLMService upstream = mock(LLMService.class);
            SummaryMemoryService service = new SummaryMemoryService(
                summaryStore, upstream, tokenCounter, Runnable::run, 40, 8);
            saveTurn(key, "一个问题", ChatTurnStatus.COMPLETED);
            when(upstream.chat(any(ChatRequest.class)))
                    .thenReturn("有效摘要").thenThrow(new IllegalStateException("模拟失败")).thenReturn("重试成功");
            service.schedule(key);
            assertThat(service.load(key, 1)).isNull();
            assertThat(service.load(key, 2).getSummary()).isEqualTo("有效摘要");
            saveTurn(key, "另一个问题", ChatTurnStatus.COMPLETED);
            service.schedule(key);
            assertThat(service.load(key, 3).getLastSeq()).isEqualTo(1);
            service.schedule(key);
            assertThat(service.load(key, 3).getLastSeq()).isEqualTo(2);
        }

        private void saveTurn(ConversationKey key, String question, ChatTurnStatus status) {
            String task = UUID.randomUUID().toString();
            store.begin(key, task, "trace", question);
            store.finish(key, task, "回答", status);
        }

        @Test @Timeout(25)
        void combinesIncrementalSummaryAndSixRecentTurnsWithoutDuplication() throws Exception {
            String id = conversationRequest(token, "POST", "", null).get("data").getAsString();
            for (int i = 1; i <= 7; i++) {
                assertThat(streamChat("question=round-" + i + "&conversationId=" + id)).contains("event:done");
            }
            awaitSummary(id, 1);
            assertThat(lastMessages().toString()).contains("round-1").doesNotContain("round-2", "分析中");
            assertThat(streamChat("question=round-8&conversationId=" + id)).contains("event:done");
            awaitSummary(id, 2);
            List<LocalModelServer.Received> calls = MODEL.received();
            JsonArray eighth = calls.get(calls.size() - 2).body().getAsJsonArray("messages");
            assertThat(eighth.toString()).contains("首轮摘要", "round-2", "round-7")
                    .containsOnlyOnce("round-8").doesNotContain("round-1", "分析中");
            assertThat(eighth.size()).isEqualTo(15);
            assertThat(lastMessages().toString()).contains("首轮摘要", "round-2").doesNotContain("round-1", "round-3");
            assertThat(summaries.selectById(id).getSummary()).isEqualTo("合并摘要");
            assertThat(conversationRequest(token, "DELETE", "/" + id, null).get("code").getAsString()).isEqualTo("0");
            assertThat(summaries.selectById(id)).isNull();
            assertThat(streamChat("question=another")).contains("event:done");
            assertThat(lastMessages()).hasSize(1);
            assertThat(lastMessages().get(0).getAsJsonObject().get("content").getAsString()).isEqualTo("another");
            assertThat(MODEL.received()).allMatch(request -> request.path().equals("/v1/chat/completions"));
        }

        private void awaitSummary(String id, long seq) {
            org.awaitility.Awaitility.await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
                ConversationSummary row = summaries.selectById(id);
                assertThat(row).isNotNull();
                assertThat(row.getLastSeq()).isEqualTo(seq);
            });
        }

        private JsonArray lastMessages() {
            List<LocalModelServer.Received> requests = MODEL.received();
            return requests.get(requests.size() - 1).body().getAsJsonArray("messages");
        }

        @Test void managesConversationsAndChecksOwner() throws Exception {
            String id = conversationRequest(token, "POST", "", "{\"title\":\"第一轮\"}").get("data").getAsString();
            assertThat(conversationRequest(token, "PUT", "/" + id, "{\"title\":\"已改名\"}").get("code").getAsString())
                .isEqualTo("0");
            JsonObject page = conversationRequest(token, "GET", "?pageNum=1&pageSize=1", null).getAsJsonObject("data");
            assertThat(page.get("total").getAsInt()).isOne();
            assertThat(page.toString()).contains("已改名", id);
            assertThat(conversationRequest(other, "GET", "/" + id + "/messages", null).get("code").getAsString())
                .isNotEqualTo("0");
            assertThat(conversationRequest(other, "DELETE", "/" + id, null).get("code").getAsString()).isNotEqualTo("0");
            assertThat(chatWith(other, "question=forbidden&conversationId=" + id)).contains("event:error");
            assertThat(MODEL.received()).isEmpty();
            assertThat(conversationRequest(token, "DELETE", "/" + id, null).get("code").getAsString()).isEqualTo("0");
            assertThat(conversationRequest(token, "GET", "", null).getAsJsonObject("data").get("total").getAsInt()).isZero();
        }

        @Test void conversationAndHistoryExposeOnlyPublicPageFields() throws Exception {
            String id = conversationRequest(token, "POST", "", "{\"title\":\"  标题  \"}").get("data").getAsString();
            JsonObject page = conversationRequest(token, "GET", "", null).getAsJsonObject("data");
            assertThat(page.keySet()).containsExactlyInAnyOrder("pageNum", "pageSize", "total", "records");
            assertThat(page.get("pageNum").getAsInt()).isOne();
            assertThat(page.get("pageSize").getAsInt()).isEqualTo(10);
            JsonObject session = page.getAsJsonArray("records").get(0).getAsJsonObject();
            assertThat(session.keySet()).containsExactlyInAnyOrder("conversationId", "title", "updatedAt");
            assertThat(session.get("title").getAsString()).isEqualTo("标题");

            assertThat(streamChat("question=first&conversationId=" + id)).contains("event:done");
            String messages = "/" + id + "/messages";
            JsonObject history = conversationRequest(token, "GET", messages + "?pageSize=1", null).getAsJsonObject("data");
            assertThat(history.get("pageSize").getAsInt()).isOne();
            JsonObject turn = history.getAsJsonArray("records").get(0).getAsJsonObject();
            assertThat(turn.keySet()).containsExactlyInAnyOrder("sequence", "taskId", "traceId", "question",
                    "answer", "status", "createdAt");
            assertThat(conversationRequest(token, "GET", messages + "?pageNum=0", null).get("code").getAsString())
                    .isEqualTo("A000001");
        }

        @Test void emptySessionHasDefaultTitleAndValidatesPaging() throws Exception {
            JsonObject created = conversationRequest(token, "POST", "", null);
            assertThat(created.get("success").getAsBoolean()).isTrue();
            assertThat(conversationRequest(token, "GET", "", null).get("data").toString()).contains("新会话");
            assertThat(conversationRequest(token, "GET", "?pageSize=101", null).get("code").getAsString())
                .isEqualTo("A000001");
            assertThat(conversationRequest(token, "POST", "", "{\"title\":\" \"}").get("code").getAsString())
                .isEqualTo("A000001");
        }

        private JsonObject conversationRequest(String sessionToken, String method, String path, String json) throws Exception {
            return call(sessionToken, method, "/rag/v3/conversations" + path, json);
        }

        private JsonObject call(String sessionToken, String method, String path, String json) throws Exception {
            HttpRequest.BodyPublisher body = json == null
                ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json);
            HttpRequest request = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(5))
                .header("s-token", sessionToken).header("Content-Type", "application/json").method(method, body).build();
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            return JsonParser.parseString(response.body()).getAsJsonObject();
        }

        @Test @Timeout(15)
        void stopWhileWaitingForFirstPacket() throws Exception {
            verifyStop("wait-first");
        }

        @Test @Timeout(15)
        void stopAfterFirstContent() throws Exception {
            verifyStop("wait-next");
        }

        private void verifyStop(String question) throws Exception {
            HttpRequest.Builder chat = HttpRequest.newBuilder(uri("/rag/v3/chat?question=" + question))
                .timeout(Duration.ofSeconds(5)).GET();
            chat.header("s-token", token);
            HttpResponse<Stream<String>> response = HTTP.send(chat.build(), HttpResponse.BodyHandlers.ofLines());
            try (Stream<String> lines = response.body()) {
                Iterator<String> events = lines.iterator();
                assertThat(events.next()).isEqualTo("event:meta");
                JsonObject meta = JsonParser.parseString(events.next().substring("data:".length())).getAsJsonObject();
                assertThat(meta.has("taskId")).isTrue();
                String id = meta.get("taskId").getAsString();
                assertThat(id).isNotBlank().isNotEqualTo(meta.get("traceId").getAsString());
                assertThat(events.next()).isEmpty();
                MODEL.started().get(3, TimeUnit.SECONDS);
                if (question.equals("wait-next")) {
                    assertThat(events.next()).isEqualTo("event:content");
                    assertThat(events.next()).contains("第一段");
                    assertThat(events.next()).isEmpty();
                }
                HttpRequest.Builder stop = HttpRequest.newBuilder(uri("/rag/v3/chat/stop?taskId=" + id))
                    .timeout(Duration.ofSeconds(3)).POST(HttpRequest.BodyPublishers.noBody());
                stop.header("s-token", other);
                assertThat(responseCode(stop.build())).isEqualTo("A000001");
                assertThat(tasks.get(id)).isNotNull();
                stop.setHeader("s-token", token);
                HttpRequest authorizedStop = stop.build();
                assertThat(responseCode(authorizedStop)).isEqualTo("0");
                assertThat(events.next()).isEqualTo("event:cancelled");
                assertThat(events.next()).contains(id, "elapsedMs");
                assertThat(events.next()).isEmpty();
                assertThat(events.hasNext()).isFalse();
                assertThat(tasks.get(id)).isNull();
                assertThat(responseCode(authorizedStop)).isEqualTo("0");
                MODEL.disconnected().get(3, TimeUnit.SECONDS);
                assertThat(MODEL.received()).hasSize(1);
                String conversationId = meta.get("conversationId").getAsString();
                HttpRequest.Builder history = HttpRequest.newBuilder(
                        uri("/rag/v3/conversations/" + conversationId + "/messages"))
                    .timeout(Duration.ofSeconds(3));
                history.header("s-token", token);
                String saved = HTTP.send(history.GET().build(), HttpResponse.BodyHandlers.ofString()).body();
                assertThat(saved).contains("\"status\":\"CANCELLED\"", id);
                if (question.equals("wait-next")) {
                    assertThat(saved).contains("第一段");
                }
            }
        }

        private String responseCode(HttpRequest request) throws Exception {
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            return JsonParser.parseString(response.body()).getAsJsonObject().get("code").getAsString();
        }

        private String streamChat(String query) throws Exception {
            return chatWith(token, query);
        }

        private String chatWith(String sessionToken, String query) throws Exception {
            HttpRequest request = HttpRequest.newBuilder(uri("/rag/v3/chat?" + query))
                .header("s-token", sessionToken).header("Accept", "text/event-stream").timeout(Duration.ofSeconds(10)).GET().build();
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/event-stream");
            return response.body();
        }
    }

    @Test void streamReadsActualSseAndCompletesCallback() throws Exception {
        StringBuffer content = new StringBuffer();
        CompletableFuture<String> completed = new CompletableFuture<>();
        StreamCancellationHandle handle = llm.streamChat("stream", new StreamCallback() {
            @Override public void onContent(String part) { content.append(part); }
            @Override public void onComplete() { completed.complete(content.toString()); }
            @Override public void onError(Throwable error) { completed.completeExceptionally(error); }
        });
        try {
            assertThat(completed.get(5, TimeUnit.SECONDS)).isEqualTo("你好，世界");
            assertThat(MODEL.received().get(0).body().get("stream").getAsBoolean()).isTrue();
        } finally {
            handle.cancel();
        }
    }

    @Test void tokenEstimateDoesNotCallModelServer() throws Exception {
        JsonObject result = post("/api/rag/tokens", "{\"text\":\"你好\"}");
        assertThat(result.get("data").getAsInt()).isEqualTo(2);
        assertThat(MODEL.received()).isEmpty();
    }

    @Test void validationErrorsUseFrameworkResponseAndSkipModelCall() throws Exception {
        JsonObject result = post("/api/rag/chat", "{\"text\":\" \"}");
        assertThat(result.get("code").getAsString()).isEqualTo("A000001");
        assertThat(result.get("message").getAsString()).isEqualTo("文本不能为空");
        assertThat(MODEL.received()).isEmpty();
    }

    @Test void businessExceptionUsesFrameworkResponse() throws Exception {
        HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(uri("/api/rag/business-error"))
            .header("s-token", authToken()).timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
        JsonObject result = JsonParser.parseString(response.body()).getAsJsonObject();
        assertThat(result.get("code").getAsString()).isNotEqualTo("0");
        assertThat(result.get("message").getAsString()).isEqualTo("测试业务异常");
    }

    @Test void exhaustedModelsReturnUnifiedFailure() throws Exception {
        JsonObject result = post("/api/rag/chat", "{\"text\":\"all-fail\"}");
        assertThat(result.get("code").getAsString()).isNotEqualTo("0");
        assertThat(MODEL.received()).hasSize(2);
    }

    private URI uri(String path) { return URI.create("http://127.0.0.1:" + port + path); }

    private JsonObject post(String path, String json) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri(path))
            .header("s-token", authToken()).timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json)).build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }
}
