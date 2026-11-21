package com.jiangwei.platform.rag;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * qwen3.7-text-embedding-flash（DashScope 原生接口）。
 *
 * <p>该模型只提供 DashScope 原生 embeddings 接口，不兼容 OpenAI 的
 * {@code /v1/embeddings}，因此这里实现 Spring AI 的 EmbeddingModel。</p>
 */
public class QwenEmbeddingModel implements EmbeddingModel {

    private final WebClient webClient;
    private final String endpoint;
    private final String apiKey;
    private final String model;
    private final int dimensions;

    public QwenEmbeddingModel(WebClient.Builder webClientBuilder,
                              String endpoint,
                              String apiKey,
                              String model,
                              int dimensions) {
        this.webClient = webClientBuilder.build();
        this.endpoint = endpoint;
        this.apiKey = apiKey;
        this.model = model;
        this.dimensions = dimensions;
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        List<String> texts = request.getInstructions();
        if (texts == null || texts.isEmpty()) {
            return new EmbeddingResponse(List.of());
        }

        Map<String, Object> body = Map.of(
                "model", model,
                "input", Map.of("texts", texts)
        );

        JsonNode root = webClient.post()
                .uri(endpoint)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .block(Duration.ofSeconds(60));

        JsonNode embeddingsNode = root == null ? null : root.path("output").path("embeddings");
        if (embeddingsNode == null || !embeddingsNode.isArray() || embeddingsNode.isEmpty()) {
            throw new IllegalStateException("Qwen embedding API 返回空结果");
        }

        List<Embedding> embeddings = new ArrayList<>(embeddingsNode.size());
        for (JsonNode item : embeddingsNode) {
            JsonNode vectorNode = item.path("embedding");
            float[] vector = new float[vectorNode.size()];
            for (int i = 0; i < vectorNode.size(); i++) {
                vector[i] = (float) vectorNode.get(i).asDouble();
            }
            int index = item.path("text_index").asInt(embeddings.size());
            embeddings.add(new Embedding(vector, index));
        }
        return new EmbeddingResponse(embeddings);
    }

    @Override
    public float[] embed(Document document) {
        String text = getEmbeddingContent(document);
        List<Embedding> results = call(new EmbeddingRequest(List.of(text), null)).getResults();
        if (results.isEmpty()) {
            throw new IllegalStateException("Qwen embedding API 未返回向量");
        }
        return results.get(0).getOutput();
    }

    @Override
    public int dimensions() {
        return dimensions;
    }
}
