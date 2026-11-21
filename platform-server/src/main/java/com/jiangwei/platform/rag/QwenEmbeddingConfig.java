package com.jiangwei.platform.rag;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * qwen3.7-text-embedding-flash 的 Spring AI EmbeddingModel 配置。
 * 覆盖 Spring AI 自动配置的 OpenAI embedding 模型。
 */
@Configuration
public class QwenEmbeddingConfig {

    @Bean
    @Primary
    public EmbeddingModel qwenEmbeddingModel(
            WebClient.Builder webClientBuilder,
            @Value("${qwen.embedding.endpoint}") String endpoint,
            @Value("${qwen.embedding.api-key:}") String apiKey,
            @Value("${qwen.embedding.model:qwen3.7-text-embedding-flash}") String model,
            @Value("${qwen.embedding.dimensions:1024}") int dimensions) {
        return new QwenEmbeddingModel(webClientBuilder, endpoint, apiKey, model, dimensions);
    }
}
