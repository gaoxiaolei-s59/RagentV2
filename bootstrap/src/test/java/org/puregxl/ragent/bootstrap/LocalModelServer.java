package org.puregxl.ragent.bootstrap;

import com.google.gson.*;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 仅绑定本机随机端口的模型模拟服务，不访问外网。
 * 模拟 OpenAI 聊天/Embedding、硅基流动与百炼 Rerank 和 SSE 协议，并保存收到的请求供断言。
 */
final class LocalModelServer implements AutoCloseable {
    record Received(String path, JsonObject body, String authorization) {}
    private final HttpServer server;
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final ConcurrentLinkedQueue<Received> received = new ConcurrentLinkedQueue<>();
    private volatile CompletableFuture<Void> started = new CompletableFuture<>();
    private volatile CompletableFuture<Void> disconnected = new CompletableFuture<>();

    LocalModelServer() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", this::respond);
            server.setExecutor(executor);
            server.start();
        } catch (IOException e) {
            executor.shutdownNow();
            throw new UncheckedIOException(e);
        }
    }

    String baseUrl() { return "http://127.0.0.1:" + server.getAddress().getPort(); }
    List<Received> received() { return List.copyOf(received); }
    CompletableFuture<Void> started() { return started; }
    CompletableFuture<Void> disconnected() { return disconnected; }
    void clear() {
        received.clear();
        started = new CompletableFuture<>();
        disconnected = new CompletableFuture<>();
    }

    /** 根据请求内容触发确定的成功或失败，测试真正经过模型客户端和路由器。 */
    private void respond(HttpExchange exchange) throws IOException {
        try (exchange) {
            String raw = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            JsonObject body = JsonParser.parseString(raw).getAsJsonObject();
            String path = exchange.getRequestURI().getPath();
            received.add(new Received(path, body, exchange.getRequestHeaders().getFirst("Authorization")));
            if (path.equals("/v1/chat/completions")) {
                chat(exchange, body);
            } else if (path.equals("/v1/embeddings")) {
                JsonArray data = new JsonArray();
                JsonArray input = body.getAsJsonArray("input");
                for (int i = 0; i < input.size(); i++) {
                    JsonObject item = new JsonObject();
                    item.addProperty("index", i);
                    if ("Qwen/Qwen3-VL-Embedding-8B".equals(body.get("model").getAsString())) {
                        JsonArray vector = new JsonArray();
                        for (int j = 0; j < 4096; j++) {
                            vector.add(i + 0.25f);
                        }
                        item.add("embedding", vector);
                    } else {
                        item.add("embedding", JsonParser.parseString("[0.1,0.2,0.3]"));
                    }
                    data.add(item);
                }
                // 验证发布时按照 index 关联切片，不能依赖模型返回数组的顺序。
                if ("Qwen/Qwen3-VL-Embedding-8B".equals(body.get("model").getAsString()) && data.size() == 2) {
                    data.add(data.remove(0));
                }
                JsonObject response = new JsonObject();
                response.add("data", data);
                send(exchange, 200, "application/json", response.toString());
            } else if (path.equals("/v1/rerank")) {
                String query = body.get("query").getAsString();
                String result = switch (query) {
                    case "unrelated" -> "{\"index\":0,\"relevance_score\":0.03}";
                    case "broken" -> "{\"index\":3,\"relevance_score\":0.99}";
                    case "问题" -> "{\"index\":1,\"relevance_score\":0.99}";
                    default -> "{\"index\":0,\"relevance_score\":0.89}";
                };
                send(exchange, 200, "application/json", "{\"results\":[" + result + "]}");
            } else if (path.equals("/rerank")) {
                send(exchange, 200, "application/json", """
                    {"output":{"results":[{"index":1,"relevance_score":0.99}]}}
                    """);
            } else {
                send(exchange, 404, "application/json", "{}");
            }
        }
    }

    private void chat(HttpExchange exchange, JsonObject body) throws IOException {
        JsonArray messages = body.getAsJsonArray("messages");
        String prompt = messages.get(messages.size() - 1).getAsJsonObject().get("content").getAsString();
        boolean primary = body.get("model").getAsString().equals("primary-model");
        if (prompt.equals("all-fail") || (prompt.equals("fallback") && primary)) {
            send(exchange, 500, "application/json", "{\"error\":\"模拟上游失败\"}");
        } else if (prompt.equals("wait-first") || prompt.equals("wait-next")) {
            waitForCancellation(exchange, prompt.equals("wait-next"));
        } else if (prompt.equals("reservation")) {
            send(exchange, 200, "text/event-stream", """
                data: {"choices":[{"delta":{"content":"可坐六人["}}]}

                data: {"choices":[{"delta":{"content":"1][99]。"}}]}

                data: [DONE]

                """);
        } else if (body.has("stream") && body.get("stream").getAsBoolean()) {
            send(exchange, 200, "text/event-stream", """
                data: {"choices":[{"delta":{"reasoning_content":"分析中"}}]}

                data: {"choices":[{"delta":{"content":"你好"}}]}

                data: {"choices":[{"delta":{"content":"，世界"}}]}

                data: [DONE]

                """);
        } else {
            JsonObject message = new JsonObject();
            message.addProperty("role", "assistant");
            if (messages.get(0).getAsJsonObject().get("content").getAsString().contains("检索问题重写")) {
                message.addProperty("content", "{\"query\":\"reservation capacity\"}");
            } else if (messages.size() == 2 && messages.get(0).getAsJsonObject().get("content").getAsString()
                    .contains("增量压缩")) {
                JsonObject input = JsonParser.parseString(prompt).getAsJsonObject();
                message.addProperty("content", input.get("previous").getAsString().isEmpty() ? "首轮摘要" : "合并摘要");
            } else {
                message.addProperty("content", "answer:" + prompt);
            }
            JsonObject choice = new JsonObject();
            choice.add("message", message);
            JsonArray choices = new JsonArray();
            choices.add(choice);
            JsonObject response = new JsonObject();
            response.add("choices", choices);
            send(exchange, 200, "application/json", response.toString());
        }
    }

    // 持续写 SSE 注释，验证取消确实关闭了模型 HTTP 连接。
    private void waitForCancellation(HttpExchange exchange, boolean sendFirst) throws IOException {
        CompletableFuture<Void> closed = disconnected;
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
        exchange.sendResponseHeaders(200, 0);
        OutputStream output = exchange.getResponseBody();
        if (sendFirst) {
            output.write("data: {\"choices\":[{\"delta\":{\"content\":\"第一段\"}}]}\n\n".getBytes(StandardCharsets.UTF_8));
        }
        output.flush();
        started.complete(null);
        try {
            for (int i = 0; i < 500; i++) {
                output.write(": ping\n\n".getBytes(StandardCharsets.UTF_8));
                output.flush();
                Thread.sleep(20);
            }
        } catch (IOException ex) {
            closed.complete(null);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private void send(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType + "; charset=UTF-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    @Override public void close() {
        server.stop(0);
        executor.shutdownNow();
    }
}
