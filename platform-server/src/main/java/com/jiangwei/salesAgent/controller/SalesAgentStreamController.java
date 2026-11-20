package com.jiangwei.salesAgent.controller;

import com.jiangwei.platform.sales.SalesAgentService;
import com.jiangwei.salesAgent.security.UserContext;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import reactor.core.publisher.Flux;

@RestController
@RequestMapping("/agent")
@RequiredArgsConstructor
@Slf4j
public class SalesAgentStreamController {

    private final SalesAgentService salesAgentService;

    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> chatStream(@Valid @RequestBody ChatRequest request) {
        UserContext.UserInfo principal = UserContext.get();
        if (principal == null || principal.userId() == null) {
            return Flux.just(ServerSentEvent.<String>builder()
                    .event("error")
                    .data("未登录或缺少销售身份，拒绝访问")
                    .build());
        }

        String memoryId = "u" + principal.userId() + ":"
                + ((request.sessionId() == null || request.sessionId().isBlank()) ? "default" : request.sessionId());

        log.info("流式请求: sessionId={}, repId={}", request.sessionId(), principal.repId());

        return salesAgentService.stream(memoryId, request.message(), principal)
                .map(token -> ServerSentEvent.<String>builder()
                        .event("token")
                        .data(token)
                        .build())
                .concatWithValues(ServerSentEvent.<String>builder()
                        .event("done")
                        .data("[DONE]")
                        .build())
                .onErrorResume(error -> {
                    log.error("流式响应出错: sessionId={}", request.sessionId(), error);
                    return Flux.just(ServerSentEvent.<String>builder()
                            .event("error")
                            .data("服务暂时不可用，请稍后重试")
                            .build());
                });
    }
}
