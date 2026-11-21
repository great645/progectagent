package com.jiangwei.platform.config;

import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import java.util.UUID;

/**
 * OpenCode Go（OpenAI 兼容）对话模型配置。
 *
 * <p>OpenCode Go 要求每个请求带 {@code x-opencode-session}，否则返回
 * 400 MissingSessionID。Spring AI 的 OpenAI 自动配置不暴露 header 配置，
 * 因此这里手动构建 OpenAiApi / OpenAiChatModel。</p>
 *
 * <p>Embedding 仍使用 DashScope，不受本配置影响。</p>
 */
@Configuration
public class OpenCodeChatConfig {

    @Bean
    @Primary
    public OpenAiChatModel openCodeChatModel(
            @Value("${spring.ai.openai.chat.base-url}") String baseUrl,
            @Value("${spring.ai.openai.chat.api-key:}") String apiKey,
            @Value("${spring.ai.openai.chat.options.model}") String model,
            @Value("${spring.ai.openai.chat.options.temperature:0.1}") Double temperature,
            @Value("${spring.ai.openai.chat.options.max-tokens:4096}") Integer maxTokens) {

        MultiValueMap<String, String> headers = new LinkedMultiValueMap<>();
        // 本地实例一个稳定 session id；如需按会话隔离，可改为按 conversationId 透传
        headers.add("x-opencode-session", UUID.randomUUID().toString());
        headers.add("User-Agent", "platform-server/1.0");

        OpenAiApi openAiApi = OpenAiApi.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .headers(headers)
                .build();

        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .model(model)
                .temperature(temperature)
                .maxTokens(maxTokens)
                .build();

        return OpenAiChatModel.builder()
                .openAiApi(openAiApi)
                .defaultOptions(options)
                .build();
    }
}
