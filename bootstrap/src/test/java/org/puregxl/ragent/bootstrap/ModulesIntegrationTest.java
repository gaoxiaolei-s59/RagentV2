package org.puregxl.ragent.bootstrap;

import cn.dev33.satoken.stp.StpUtil;
import com.google.gson.*;
import org.puregxl.ragent.testfixture.TestErrorConfiguration;
import org.junit.jupiter.api.*;
import org.puregxl.ragent.framework.web.GlobalExceptionHandler;
import org.puregxl.ragent.infra.chat.*;
import org.puregxl.ragent.infra.embedding.EmbeddingService;
import org.puregxl.ragent.infra.rerank.RerankService;
import org.puregxl.ragent.rag.rag.task.ChatTaskManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.annotation.DirtiesContext;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;

/** 从测试消费者的真实 HTTP 入口验证 framework → infra → 模型 HTTP 协议整条链路。 */
@SpringBootTest(classes = BootstrapApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"spring.main.banner-mode=off", "server.address=127.0.0.1", "ai.selection.failure-threshold=100",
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

    /** 所有供应商地址指向测试服务器；测试专用占位 Key 不对应任何真实账号。 */
    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry properties) {
        for (String provider : List.of("ollama", "bailian")) {
            properties.add("ai.providers." + provider + ".url", MODEL::baseUrl);
            properties.add("ai.providers." + provider + ".api-key", () -> "local-test-key");
        }
        properties.add("ai.providers.ollama.endpoints.chat", () -> "/v1/chat/completions");
        properties.add("ai.providers.ollama.endpoints.embedding", () -> "/v1/embeddings");
        properties.add("ai.providers.bailian.endpoints.rerank", () -> "/rerank");
        properties.add("ai.chat.default-model", () -> "primary");
        candidate(properties, "chat", 0, "primary", "ollama", "primary-model");
        properties.add("ai.chat.candidates[0].supports-thinking", () -> true);
        candidate(properties, "chat", 1, "backup", "ollama", "backup-model");
        candidate(properties, "embedding", 0, "embedding", "ollama", "embedding-model");
        candidate(properties, "rerank", 0, "rerank", "bailian", "rerank-model");
    }

    private static void candidate(DynamicPropertyRegistry registry, String capability, int index,
                                  String id, String provider, String model) {
        String prefix = "ai." + capability + ".candidates[" + index + "].";
        registry.add(prefix + "id", () -> id);
        registry.add(prefix + "provider", () -> provider);
        registry.add(prefix + "model", () -> model);
    }

    @BeforeEach void clearRequests() { MODEL.clear(); }
    @AfterAll static void stopModelServer() { MODEL.close(); }

    @Test void discoversBothModulesWithoutScanningTheirPackages() {
        assertThat(context.getBeansOfType(LLMService.class)).hasSize(1);
        assertThat(context.getBeansOfType(EmbeddingService.class)).hasSize(1);
        assertThat(context.getBeansOfType(RerankService.class)).hasSize(1);
        assertThat(context.getBeansOfType(GlobalExceptionHandler.class)).hasSize(1);
        assertThat(context.containsBean("sqlSessionFactory")).isFalse();
    }

    @Test void chatUsesRealHttpClientAndUnifiedResult() throws Exception {
        JsonObject result = post("/api/rag/chat", "{\"text\":\"hello\"}");
        assertThat(result.get("code").getAsString()).isEqualTo("0");
        assertThat(result.get("data").getAsString()).isEqualTo("answer:hello");
        assertThat(MODEL.received()).hasSize(1);
        var request = MODEL.received().get(0);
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

    @Test void chatStreamsModelDeltasAndKeepsConversationId() throws Exception {
        String events = streamChat("question=stream&conversationId=conv-1&deepThinking=true");
        assertThat(events).containsSubsequence("event:meta", "\"conversationId\":\"conv-1\"",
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
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        String first = chatWith(client, "question=first&deepThinking=true");
        String meta = first.lines().filter(line -> line.startsWith("data:")).findFirst().orElseThrow();
        String id = JsonParser.parseString(meta.substring(5)).getAsJsonObject().get("conversationId").getAsString();
        assertThat(chatWith(client, "question=all-fail&conversationId=" + id)).contains("event:error");
        assertThat(chatWith(client, "question=followup&conversationId=" + id)).contains("event:done");
        var requests = MODEL.received();
        JsonArray messages = requests.get(requests.size() - 1).body().getAsJsonArray("messages");
        assertThat(messages).isEqualTo(JsonParser.parseString("""
            [{"role":"user","content":"first"},{"role":"assistant","content":"你好，世界"},{"role":"user","content":"followup"}]"""));
        var history = conversationRequest(client, "GET", "/" + id + "/messages", null).getAsJsonObject("data");
        assertThat(history.get("total").getAsInt()).isEqualTo(3);
        assertThat(history.getAsJsonArray("records").get(1).getAsJsonObject().get("status").getAsString())
            .isEqualTo("FAILED");
        assertThat(history.toString()).doesNotContain("分析中");
        assertThat(chatWith(client, "question=new")).contains("event:done");
        assertThat(MODEL.received().get(requests.size()).body().getAsJsonArray("messages").size()).isOne();
    }

    @Test void managesConversationsAndChecksOwner() throws Exception {
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        String id = conversationRequest(client, "POST", "", "{\"title\":\"第一轮\"}").get("data").getAsString();
        assertThat(conversationRequest(client, "PUT", "/" + id, "{\"title\":\"已改名\"}").get("code").getAsString())
            .isEqualTo("0");
        var page = conversationRequest(client, "GET", "?pageNum=1&pageSize=1", null).getAsJsonObject("data");
        assertThat(page.get("total").getAsInt()).isOne();
        assertThat(page.toString()).contains("已改名", id);
        assertThat(conversationRequest(HTTP, "GET", "/" + id + "/messages", null).get("code").getAsString())
            .isNotEqualTo("0");
        assertThat(conversationRequest(HTTP, "DELETE", "/" + id, null).get("code").getAsString()).isNotEqualTo("0");
        assertThat(chatWith(HTTP, "question=forbidden&conversationId=" + id)).contains("event:error");
        assertThat(MODEL.received()).isEmpty();
        assertThat(conversationRequest(client, "DELETE", "/" + id, null).get("code").getAsString()).isEqualTo("0");
        assertThat(conversationRequest(client, "GET", "", null).getAsJsonObject("data").get("total").getAsInt()).isZero();
    }

    @Test void emptySessionHasDefaultTitleAndValidatesPaging() throws Exception {
        var client = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        JsonObject created = conversationRequest(client, "POST", "", null);
        assertThat(created.get("success").getAsBoolean()).isTrue();
        assertThat(conversationRequest(client, "GET", "", null).get("data").toString()).contains("新会话");
        assertThat(conversationRequest(client, "GET", "?pageSize=101", null).get("code").getAsString())
            .isEqualTo("A000001");
        assertThat(conversationRequest(client, "POST", "", "{\"title\":\" \"}").get("code").getAsString())
            .isEqualTo("A000001");
    }

    private JsonObject conversationRequest(HttpClient client, String method, String path, String json) throws Exception {
        var body = json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json);
        var request = HttpRequest.newBuilder(uri("/rag/v3/conversations" + path)).timeout(Duration.ofSeconds(5))
            .header("Content-Type", "application/json").method(method, body).build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    @Test @Timeout(15)
    void stopWhileWaitingForFirstPacket() throws Exception {
        verifyStop("wait-first", null, null);
    }

    @Test @Timeout(15)
    void stopAfterFirstContent() throws Exception {
        String owner = StpUtil.createLoginSession("chat-owner");
        String other = StpUtil.createLoginSession("other-user");
        try {
            verifyStop("wait-next", owner, other);
        } finally {
            StpUtil.logoutByTokenValue(owner);
            StpUtil.logoutByTokenValue(other);
        }
    }

    private void verifyStop(String question, String ownerToken, String otherToken) throws Exception {
        var owner = ownerToken == null ? HttpClient.newBuilder().cookieHandler(new CookieManager()).build() : HTTP;
        var chat = HttpRequest.newBuilder(uri("/rag/v3/chat?question=" + question))
            .timeout(Duration.ofSeconds(5)).GET();
        if (ownerToken != null) {
            chat.header("s-token", ownerToken);
        }
        var response = owner.send(chat.build(), HttpResponse.BodyHandlers.ofLines());
        try (var lines = response.body()) {
            var events = lines.iterator();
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
            var stop = HttpRequest.newBuilder(uri("/rag/v3/chat/stop?taskId=" + id))
                .timeout(Duration.ofSeconds(3)).POST(HttpRequest.BodyPublishers.noBody());
            if (otherToken != null) {
                stop.header("s-token", otherToken);
            }
            assertThat(stopCode(HTTP, stop.build())).isEqualTo("A000001");
            assertThat(tasks.get(id)).isNotNull();
            if (ownerToken != null) {
                stop.setHeader("s-token", ownerToken);
            }
            var authorizedStop = stop.build();
            assertThat(stopCode(owner, authorizedStop)).isEqualTo("0");
            assertThat(events.next()).isEqualTo("event:cancelled");
            assertThat(events.next()).contains(id, "elapsedMs");
            assertThat(events.next()).isEmpty();
            assertThat(events.hasNext()).isFalse();
            assertThat(tasks.get(id)).isNull();
            assertThat(stopCode(owner, authorizedStop)).isEqualTo("0");
            MODEL.disconnected().get(3, TimeUnit.SECONDS);
            assertThat(MODEL.received()).hasSize(1);
            String conversationId = meta.get("conversationId").getAsString();
            var history = HttpRequest.newBuilder(uri("/rag/v3/conversations/" + conversationId + "/messages"))
                .timeout(Duration.ofSeconds(3));
            if (ownerToken != null) {
                history.header("s-token", ownerToken);
            }
            String saved = owner.send(history.GET().build(), HttpResponse.BodyHandlers.ofString()).body();
            assertThat(saved).contains("\"status\":\"CANCELLED\"", id);
            if (question.equals("wait-next")) {
                assertThat(saved).contains("第一段");
            }
        }
    }

    private String stopCode(HttpClient client, HttpRequest request) throws Exception {
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return JsonParser.parseString(response.body()).getAsJsonObject().get("code").getAsString();
    }

    private String streamChat(String query) throws Exception {
        return chatWith(HTTP, query);
    }

    private String chatWith(HttpClient client, String query) throws Exception {
        var request = HttpRequest.newBuilder(uri("/rag/v3/chat?" + query))
            .header("Accept", "text/event-stream").timeout(Duration.ofSeconds(10)).GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElseThrow()).startsWith("text/event-stream");
        return response.body();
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
        var response = HTTP.send(HttpRequest.newBuilder(uri("/api/rag/business-error"))
            .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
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
        var request = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(json)).build();
        var response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }
}
