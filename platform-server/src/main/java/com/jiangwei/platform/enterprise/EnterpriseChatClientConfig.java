package com.jiangwei.platform.enterprise;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class EnterpriseChatClientConfig {

    @Bean("enterpriseChatClient")
    public ChatClient enterpriseChatClient(ChatModel chatModel,
                                           @Qualifier("salesChatMemory") ChatMemory chatMemory,
                                           EnterpriseInsightTool insightTool) {
        return ChatClient.builder(chatModel)
                .defaultToolCallbacks(java.util.Arrays.stream(ToolCallbacks.from(insightTool)).toList())
                .defaultAdvisors(MessageChatMemoryAdvisor.builder(chatMemory).build())
                .build();
    }
}
