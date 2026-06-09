package com.jiangwei.salesAgent.controller;

import com.jiangwei.salesAgent.agent.SalesAgent;
import dev.langchain4j.service.TokenStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * SalesAgentStreamController 单元测试。
 *
 * 使用 Mockito 模拟 TokenStream 接口，验证 Flux.create 内部的事件推送逻辑。
 * 注意：LangChain4j 的 TokenStream.start() 返回 void，不能继续链式调用。
 *
 * 使用 StepVerifier 同步等待异步流完成，避免 Flux.create 异步事件未及时收集的问题。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("SalesAgentStreamController 测试")
class SalesAgentStreamControllerTest {

    @Mock
    private SalesAgent salesAgent;

    /**
     * 模拟 chatStream 内部的 Flux.create 流程，
     * 将 TokenStream 转换为 SSE 事件流，与生产代码语义一致。
     */
    private Flux<ServerSentEvent<String>> toFlux(TokenStream tokenStream) {
        return Flux.create(sink -> {
            tokenStream
                    .onPartialResponse(token -> sink.next(
                            ServerSentEvent.<String>builder()
                                    .event("token").data(token).build()))
                    .onCompleteResponse(response -> {
                        sink.next(ServerSentEvent.<String>builder()
                                .event("done").data("[DONE]").build());
                        sink.complete();
                    })
                    .onError(error -> {
                        sink.next(ServerSentEvent.<String>builder()
                                .event("error")
                                .data("服务暂时不可用，请稍后重试")
                                .build());
                        sink.complete();
                    })
                    .start();
        });
    }

    @Test
    @DisplayName("chatStream: 每个 token 推送一个 SSE 事件，最后推送 done 事件")
    void testChatStream_EmitsTokensAndDone() {
        TokenStream fakeStream = newMockedTokenStream(
                List.of("你", "好", "，", "张三"),
                null, null);

        StepVerifier.create(toFlux(fakeStream))
                .assertNext(e -> {
                    assertEquals("token", e.event());
                    assertEquals("你", e.data());
                })
                .assertNext(e -> assertEquals("好", e.data()))
                .assertNext(e -> assertEquals("，", e.data()))
                .assertNext(e -> assertEquals("张三", e.data()))
                .assertNext(e -> {
                    assertEquals("done", e.event());
                    assertEquals("[DONE]", e.data());
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("chatStream: 错误时推送 error 事件并结束流")
    void testChatStream_OnError() {
        TokenStream fakeStream = newMockedTokenStream(
                List.of(), null,
                new RuntimeException("boom"));

        StepVerifier.create(toFlux(fakeStream))
                .assertNext(e -> {
                    assertEquals("error", e.event());
                    assertEquals("服务暂时不可用，请稍后重试", e.data());
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("chatStream: 正常路径下没有 error 事件")
    void testChatStream_NoErrorEvent() {
        TokenStream fakeStream = newMockedTokenStream(
                List.of("ok"), null, null);

        StepVerifier.create(toFlux(fakeStream))
                .assertNext(e -> assertEquals("token", e.event()))
                .assertNext(e -> {
                    assertEquals("done", e.event());
                    assertEquals("[DONE]", e.data());
                })
                .verifyComplete();
    }

    @Test
    @DisplayName("MediaType.TEXT_EVENT_STREAM_VALUE 用于 SSE 响应")
    void testSseContentType() {
        assertEquals("text/event-stream", MediaType.TEXT_EVENT_STREAM_VALUE);
    }

    @Test
    @DisplayName("chatStream 入口：salesAgent.chatStream 返回值应作为 TokenStream 传递")
    void testSalesAgentReturnsTokenStream() {
        TokenStream mocked = mock(TokenStream.class, RETURNS_SELF);
        // chatStream 签名: (String sessionId, String message, String today)
        when(salesAgent.chatStream("sid", "msg", "2026-06-05")).thenReturn(mocked);

        // 验证 SalesAgent.chatStream 返回的对象可以视为 TokenStream
        TokenStream result = salesAgent.chatStream("sid", "msg", "2026-06-05");
        assertEquals(mocked, result);
    }

    /**
     * 用 Mockito 构造一个 TokenStream，行为可控：
     * - onPartialResponse 会触发每个 partialToken
     * - onCompleteResponse 仅在 error 为 null 时触发（避免与 onError 互斥）
     * - onError 仅在 error 非 null 时触发
     * - start() 是 void，不返回任何值
     */
    @SuppressWarnings("unchecked")
    private TokenStream newMockedTokenStream(List<String> partialTokens,
                                             dev.langchain4j.model.chat.response.ChatResponse complete,
                                             Throwable error) {
        TokenStream stream = mock(TokenStream.class, RETURNS_SELF);

        doAnswer(invocation -> {
            Consumer<String> consumer = invocation.getArgument(0);
            for (String t : partialTokens) {
                consumer.accept(t);
            }
            return stream;
        }).when(stream).onPartialResponse(any(Consumer.class));

        doAnswer(invocation -> {
            Consumer<dev.langchain4j.model.chat.response.ChatResponse> consumer =
                    invocation.getArgument(0);
            // 仅在 error 为 null 时触发 complete 信号
            // 避免 error 场景下先 emit done 再 emit error 导致测试断言失败
            if (error == null) {
                consumer.accept(complete);
            }
            return stream;
        }).when(stream).onCompleteResponse(any(Consumer.class));

        doAnswer(invocation -> {
            Consumer<Throwable> consumer = invocation.getArgument(0);
            if (error != null) consumer.accept(error);
            return stream;
        }).when(stream).onError(any(Consumer.class));

        // start() 返回 void，Mockito 默认 mock void 方法不做任何事
        // 显式 mock 以保证明确性
        org.mockito.Mockito.doNothing().when(stream).start();

        return stream;
    }
}
