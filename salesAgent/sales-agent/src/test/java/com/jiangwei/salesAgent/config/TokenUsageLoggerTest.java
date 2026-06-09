package com.jiangwei.salesAgent.config;

import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * TokenUsageLogger 单元测试。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("TokenUsageLogger 测试")
class TokenUsageLoggerTest {

    @Test
    @DisplayName("onResponse: 累加 input / output 计数器")
    void testOnResponse_AccumulatesCounters() {
        MeterRegistry registry = new SimpleMeterRegistry();
        TokenUsageLogger logger = new TokenUsageLogger(registry);

        TokenUsage usage = mock(TokenUsage.class);
        when(usage.inputTokenCount()).thenReturn(1000);
        when(usage.outputTokenCount()).thenReturn(500);

        ChatResponse response = mock(ChatResponse.class);
        when(response.tokenUsage()).thenReturn(usage);

        ChatModelResponseContext ctx = mock(ChatModelResponseContext.class);
        when(ctx.chatResponse()).thenReturn(response);

        logger.onResponse(ctx);

        Counter inputCounter = registry.find("llm.tokens.input").counter();
        Counter outputCounter = registry.find("llm.tokens.output").counter();

        assertEquals(1000.0, inputCounter.count());
        assertEquals(500.0, outputCounter.count());
    }

    @Test
    @DisplayName("onResponse: 多次调用累加值")
    void testOnResponse_AccumulatesMultipleTimes() {
        MeterRegistry registry = new SimpleMeterRegistry();
        TokenUsageLogger logger = new TokenUsageLogger(registry);

        TokenUsage usage = mock(TokenUsage.class);
        when(usage.inputTokenCount()).thenReturn(100);
        when(usage.outputTokenCount()).thenReturn(50);

        ChatResponse response = mock(ChatResponse.class);
        when(response.tokenUsage()).thenReturn(usage);

        ChatModelResponseContext ctx = mock(ChatModelResponseContext.class);
        when(ctx.chatResponse()).thenReturn(response);

        logger.onResponse(ctx);
        logger.onResponse(ctx);
        logger.onResponse(ctx);

        Counter inputCounter = registry.find("llm.tokens.input").counter();
        Counter outputCounter = registry.find("llm.tokens.output").counter();

        assertEquals(300.0, inputCounter.count());
        assertEquals(150.0, outputCounter.count());
    }

    @Test
    @DisplayName("onResponse: tokenUsage 为 null 时不抛异常也不增加计数")
    void testOnResponse_NullUsage() {
        MeterRegistry registry = new SimpleMeterRegistry();
        TokenUsageLogger logger = new TokenUsageLogger(registry);

        ChatResponse response = mock(ChatResponse.class);
        when(response.tokenUsage()).thenReturn(null);

        ChatModelResponseContext ctx = mock(ChatModelResponseContext.class);
        when(ctx.chatResponse()).thenReturn(response);

        logger.onResponse(ctx);

        Counter inputCounter = registry.find("llm.tokens.input").counter();
        Counter outputCounter = registry.find("llm.tokens.output").counter();

        assertEquals(0.0, inputCounter.count());
        assertEquals(0.0, outputCounter.count());
    }

    @Test
    @DisplayName("onResponse: tokenCount 字段为 null 时按 0 处理")
    void testOnResponse_NullTokenCount() {
        MeterRegistry registry = new SimpleMeterRegistry();
        TokenUsageLogger logger = new TokenUsageLogger(registry);

        TokenUsage usage = mock(TokenUsage.class);
        when(usage.inputTokenCount()).thenReturn(null);
        when(usage.outputTokenCount()).thenReturn(null);

        ChatResponse response = mock(ChatResponse.class);
        when(response.tokenUsage()).thenReturn(usage);

        ChatModelResponseContext ctx = mock(ChatModelResponseContext.class);
        when(ctx.chatResponse()).thenReturn(response);

        logger.onResponse(ctx);

        Counter inputCounter = registry.find("llm.tokens.input").counter();
        assertEquals(0.0, inputCounter.count());
    }
}
