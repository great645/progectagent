package com.jiangwei.platform.sales;

import com.jiangwei.salesAgent.security.UserContext;
import com.jiangwei.salesAgent.tool.AnomalyDetectionTool;
import com.jiangwei.salesAgent.tool.ChartGeneratorTool;
import com.jiangwei.salesAgent.tool.SalesQueryTool;
import com.jiangwei.salesAgent.tool.SalesSummaryTool;
import com.jiangwei.salesAgent.tool.SalesTrendTool;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.ChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.Arrays;
import java.util.List;

/**
 * 销售域 Spring AI ChatClient：工具 + 记忆 Advisor。
 */
@Configuration
public class SalesChatClientConfig {

    @Bean("salesChatMemory")
    public ChatMemory salesChatMemory(ChatMemoryRepository repository) {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(repository)
                .maxMessages(20)
                .build();
    }

    @Bean("dataChatClient")
    public ChatClient dataChatClient(ChatModel chatModel,
                                     @Qualifier("salesChatMemory") ChatMemory chatMemory,
                                     SalesQueryTool queryTool,
                                     SalesSummaryTool summaryTool,
                                     SalesTrendTool trendTool,
                                     ChartGeneratorTool chartTool,
                                     AnomalyDetectionTool anomalyTool) {
        List<ToolCallback> callbacks = Arrays.stream(ToolCallbacks.from(
                        queryTool, summaryTool, trendTool, chartTool, anomalyTool))
                .<ToolCallback>map(SalesToolCallback::new)
                .toList();
        return ChatClient.builder(chatModel)
                .defaultToolCallbacks(callbacks)
                .defaultAdvisors(MessageChatMemoryAdvisor.builder(chatMemory).build())
                .build();
    }
}
