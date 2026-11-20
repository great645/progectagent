package com.jiangwei.platform.config;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiStreamingChatModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * P2 过渡：LangChain4j 自动配置与 Spring AI 的 bean 名冲突
 * （两者都叫 openAiChatModel），因此排除 LangChain4j 的 AutoConfig，
 * 在这里用唯一的名字手动创建销售域所需的两个模型。
 *
 * <p>P5 移除 LangChain4j 后，本类一并删除。</p>
 */
@Configuration
public class SalesAiConfig {

    @Bean("salesChatModel")
    public ChatModel salesChatModel(
            @Value("${langchain4j.open-ai.chat-model.base-url}") String baseUrl,
            @Value("${langchain4j.open-ai.chat-model.api-key}") String apiKey,
            @Value("${langchain4j.open-ai.chat-model.model-name}") String modelName,
            @Value("${langchain4j.open-ai.chat-model.temperature:0.1}") Double temperature,
            @Value("${langchain4j.open-ai.chat-model.max-tokens:2048}") Integer maxTokens) {
        return OpenAiChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName(modelName)
                .temperature(temperature)
                .maxTokens(maxTokens)
                .build();
    }

    @Bean("salesStreamingChatModel")
    public StreamingChatModel salesStreamingChatModel(
            @Value("${langchain4j.open-ai.streaming-chat-model.base-url}") String baseUrl,
            @Value("${langchain4j.open-ai.streaming-chat-model.api-key}") String apiKey,
            @Value("${langchain4j.open-ai.streaming-chat-model.model-name}") String modelName,
            @Value("${langchain4j.open-ai.streaming-chat-model.temperature:0.1}") Double temperature,
            @Value("${langchain4j.open-ai.streaming-chat-model.max-tokens:2048}") Integer maxTokens) {
        return OpenAiStreamingChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName(modelName)
                .temperature(temperature)
                .maxTokens(maxTokens)
                .build();
    }
}
