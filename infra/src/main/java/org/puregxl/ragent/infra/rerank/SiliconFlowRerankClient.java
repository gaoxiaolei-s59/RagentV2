package org.puregxl.ragent.infra.rerank;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import lombok.RequiredArgsConstructor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.puregxl.ragent.framework.convention.RetrievedChunk;
import org.puregxl.ragent.infra.config.AIModelProperties;
import org.puregxl.ragent.infra.enums.ModelCapability;
import org.puregxl.ragent.infra.enums.ModelProvider;
import org.puregxl.ragent.infra.http.HttpMediaTypes;
import org.puregxl.ragent.infra.http.HttpResponseHelper;
import org.puregxl.ragent.infra.http.ModelClientErrorType;
import org.puregxl.ragent.infra.http.ModelClientException;
import org.puregxl.ragent.infra.http.ModelUrlResolver;
import org.puregxl.ragent.infra.model.ModelTarget;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 硅基流动文本重排。只信任响应中的下标和相关性，来源与正文均取自原始候选。 */
@RequiredArgsConstructor
public class SiliconFlowRerankClient implements RerankClient {
    private final OkHttpClient httpClient;

    @Override
    public String provider() {
        return ModelProvider.SILICON_FLOW.getId();
    }

    @Override
    public List<RetrievedChunk> rerank(String query, List<RetrievedChunk> candidates, int topN, ModelTarget target) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        // 即便只有一个候选，也需要模型分数来决定能否作为回答依据。
        int limit = topN > 0 ? Math.min(topN, candidates.size()) : candidates.size();
        AIModelProperties.ProviderConfig config = HttpResponseHelper.requireProvider(target, provider());
        HttpResponseHelper.requireApiKey(config, provider());
        JsonArray documents = new JsonArray();
        for (RetrievedChunk chunk : candidates) {
            documents.add(chunk.getText());
        }
        JsonObject body = new JsonObject();
        body.addProperty("model", HttpResponseHelper.requireModel(target, provider()));
        body.addProperty("query", query);
        body.add("documents", documents);
        body.addProperty("top_n", limit);
        body.addProperty("return_documents", false);
        Request request = new Request.Builder()
                .url(ModelUrlResolver.resolveUrl(config, target.candidate(), ModelCapability.RERANK))
                .header("Authorization", "Bearer " + config.getApiKey())
                .post(RequestBody.create(body.toString(), HttpMediaTypes.JSON))
                .build();
        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new ModelClientException("硅基流动精排失败 HTTP " + response.code(),
                        ModelClientErrorType.fromHttpStatus(response.code()), response.code());
            }
            return parse(HttpResponseHelper.parseJson(response.body(), provider()), candidates, limit);
        } catch (IOException failure) {
            throw new ModelClientException("硅基流动精排网络异常", ModelClientErrorType.NETWORK_ERROR, null, failure);
        } catch (JsonParseException | ArithmeticException | NumberFormatException failure) {
            throw invalidResponse();
        }
    }

    private List<RetrievedChunk> parse(JsonObject response, List<RetrievedChunk> candidates, int limit) {
        if (response == null || !response.has("results") || !response.get("results").isJsonArray()) {
            throw invalidResponse();
        }
        JsonArray results = response.getAsJsonArray("results");
        if (results.size() != limit) {
            throw invalidResponse();
        }
        Set<Integer> seen = new HashSet<>();
        List<RetrievedChunk> ranked = new ArrayList<>(limit);
        for (JsonElement result : results) {
            if (!result.isJsonObject()) {
                throw invalidResponse();
            }
            JsonObject item = result.getAsJsonObject();
            JsonElement index = item.get("index");
            JsonElement score = item.get("relevance_score");
            if (!isNumber(index) || !isNumber(score)) {
                throw invalidResponse();
            }
            int position = index.getAsBigDecimal().intValueExact();
            double value = score.getAsDouble();
            if (position < 0 || position >= candidates.size() || !seen.add(position)
                    || !Double.isFinite(value) || value < 0 || value > 1) {
                throw invalidResponse();
            }
            RetrievedChunk original = candidates.get(position);
            ranked.add(new RetrievedChunk(original.getId(), original.getDocId(), original.getText(), (float) value));
        }
        ranked.sort(Comparator.comparing(RetrievedChunk::getScore).reversed());
        return ranked;
    }

    private boolean isNumber(JsonElement element) {
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber();
    }

    private ModelClientException invalidResponse() {
        return new ModelClientException("硅基流动精排返回的索引或分数无效", ModelClientErrorType.INVALID_RESPONSE, null);
    }
}
