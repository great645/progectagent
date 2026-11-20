package com.jiangwei.salesAgent.controller;

import com.jiangwei.salesAgent.agent.SalesAgent;
import com.jiangwei.salesAgent.security.PermissionContextService;
import com.jiangwei.salesAgent.security.UserContext;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

import java.time.LocalDate;

@RestController
@RequestMapping("/agent")
@RequiredArgsConstructor
@Slf4j
public class SalesAgentStreamController {

    private final SalesAgent salesAgent;
    private final PermissionContextService permissionContextService;

    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> chatStream(@Valid @RequestBody ChatRequest request) {

        log.info("流式请求: sessionId={}", request.sessionId());

        // 在 Servlet 线程上生成带用户前缀的会话 ID；工具执行线程会据此恢复 UserContext
        String memoryId = permissionContextService.scopedMemoryId(
                UserContext.get(), request.sessionId());

        return Flux.create(sink -> {
            salesAgent.chatStream(memoryId, request.message(), LocalDate.now().toString())
                    .onPartialResponse(token -> {
                        // 每个 token（词片）推送一个 SSE 事件
                        sink.next(ServerSentEvent.<String>builder()
                                .event("token")
                                .data(token)
                                .build());
                    })
                    .onCompleteResponse(response -> {
                        // 推送结束信号
                        sink.next(ServerSentEvent.<String>builder()
                                .event("done")
                                .data("[DONE]")
                                .build());
                        sink.complete();
                        log.info("流式响应完成: sessionId={}", request.sessionId());
                    })
                    .onError(error -> {
                        log.error("流式响应出错: sessionId={}", request.sessionId(), error);
                        sink.next(ServerSentEvent.<String>builder()
                                .event("error")
                                .data("服务暂时不可用，请稍后重试")
                                .build());
                        sink.complete();
                    })
                    .start();
        });
    }
}