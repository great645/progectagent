package com.jiangwei.platform.chat;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiangwei.platform.conversation.entity.ChatConversation;
import com.jiangwei.platform.conversation.entity.ConversationMessage;
import com.jiangwei.platform.conversation.service.ConversationService;
import com.jiangwei.platform.sales.ChartCollector;
import com.jiangwei.platform.sales.SalesAgentService;
import com.jiangwei.ragkb.dto.RagResponse;
import com.jiangwei.ragkb.service.HybridRetrieverService;
import com.jiangwei.salesAgent.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Flux;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 统一聊天入口：一个 POST /api/v1/chat/stream，按 mode 分发 DOC / DATA。
 * 事件：meta / status / token / sources / done / error。
 */
@RestController
@RequestMapping("/api/v1/chat")
@RequiredArgsConstructor
@Slf4j
public class UnifiedChatController {

    private static final Set<String> MODES = Set.of("DOC", "DATA");

    private final ConversationService conversationService;
    private final DocChatService docChatService;
    private final SalesAgentService salesAgentService;
    private final ObjectMapper objectMapper;

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(@RequestBody UnifiedChatRequest request) {
        Long userId = currentUserId();
        String role = currentRole();
        String mode = request.mode() == null ? "" : request.mode().trim().toUpperCase(Locale.ROOT);

        if (!MODES.contains(mode)) {
            return Flux.just(error(400, "mode 必须是 DOC 或 DATA"));
        }
        if ("DOC".equals(mode) && role.startsWith("SALES_")) {
            return Flux.just(error(403, "当前角色无权使用文档问答"));
        }
        if ("DATA".equals(mode) && !role.startsWith("SALES_") && !"ADMIN".equals(role)) {
            return Flux.just(error(403, "当前角色无权使用数据问数"));
        }
        if (request.question() == null || request.question().isBlank()) {
            return Flux.just(error(400, "question 不能为空"));
        }

        ChatConversation conversation;
        try {
            conversation = resolveConversation(userId, mode, request);
        } catch (ResponseStatusException e) {
            return Flux.just(error(e.getStatusCode().value(), e.getReason()));
        }

        conversationService.append(conversation.getId(), userId, "USER",
                request.question(), null, null, null);
        long start = System.currentTimeMillis();
        StringBuilder answer = new StringBuilder();

        Flux<String> tokenFlux;
        List<HybridRetrieverService.ScoredChunk> chunks = List.of();
        ChartCollector chartCollector = new ChartCollector();
        try {
            if ("DOC".equals(mode)) {
                DocChatService.Prepared prepared = docChatService.prepare(request.question(), request.kbIds());
                tokenFlux = prepared.tokens();
                chunks = prepared.chunks();
            } else {
                UserContext.UserInfo principal = UserContext.get();
                if (principal == null || principal.userId() == null) {
                    return Flux.just(error(403, "缺少销售身份，拒绝访问"));
                }
                // ADMIN 映射为总监范围（spec 7.2：ADMIN 可看销售全量）
                if ("ADMIN".equals(role)) {
                    principal = new UserContext.UserInfo(principal.userId(), principal.username(),
                            "SALES_DIRECTOR", null, null);
                }
                tokenFlux = salesAgentService.stream(conversation.getId().toString(),
                        request.question(), principal, chartCollector);
            }
        } catch (Exception e) {
            log.error("统一问答准备失败", e);
            return Flux.just(error(500, "检索/准备失败，请稍后重试"));
        }

        List<HybridRetrieverService.ScoredChunk> finalChunks = chunks;
        String statusType = "DOC".equals(mode) ? "RETRIEVING" : "ANALYZING";
        Flux<ServerSentEvent<String>> meta = Flux.just(sse("meta", json(Map.of(
                "conversationId", conversation.getId().toString(),
                "mode", mode))));
        Flux<ServerSentEvent<String>> status = Flux.just(sse("status", json(Map.of("type", statusType))));
        Flux<ServerSentEvent<String>> tokens = tokenFlux
                .doOnNext(answer::append)
                .map(token -> sse("token", token));
        Flux<ServerSentEvent<String>> chart = Flux.defer(() -> {
            if (!"DATA".equals(mode)) {
                return Flux.<ServerSentEvent<String>>empty();
            }
            String chartJson = chartCollector.get();
            return chartJson == null
                    ? Flux.<ServerSentEvent<String>>empty()
                    : Flux.just(sse("chart", chartJson));
        });
        Flux<ServerSentEvent<String>> sources = Flux.defer(() -> {
            if (!"DOC".equals(mode) || finalChunks.isEmpty()) {
                return Flux.<ServerSentEvent<String>>empty();
            }
            List<RagResponse.Source> list = docChatService.sources(answer.toString(), finalChunks);
            return list.isEmpty()
                    ? Flux.<ServerSentEvent<String>>empty()
                    : Flux.just(sse("sources", json(list)));
        });
        Flux<ServerSentEvent<String>> done = Flux.defer(() -> {
            int latency = (int) (System.currentTimeMillis() - start);
            String sourcesJson = null;
            if ("DOC".equals(mode) && !finalChunks.isEmpty()) {
                try {
                    sourcesJson = json(docChatService.sources(answer.toString(), finalChunks));
                } catch (Exception ignored) {
                    // 来源序列化失败不影响主回答
                }
            }
            ConversationMessage message = conversationService.append(conversation.getId(), userId,
                    "ASSISTANT", answer.toString(), sourcesJson,
                    "DATA".equals(mode) ? chartCollector.get() : null, latency);
            return Flux.just(sse("done", json(Map.of(
                    "latencyMs", latency,
                    "messageId", message.getId()))));
        });

        return Flux.<ServerSentEvent<String>>concat(meta, status, tokens, chart, sources, done)
                .onErrorResume(ex -> {
                    log.error("统一问答失败: conversationId={}", conversation.getId(), ex);
                    return Flux.just(error(500, "生成失败，请稍后重试"));
                });
    }

    private ChatConversation resolveConversation(Long userId, String mode, UnifiedChatRequest request) {
        String conversationId = request.conversationId();
        if (conversationId != null && !conversationId.isBlank()) {
            UUID id;
            try {
                id = UUID.fromString(conversationId);
            } catch (IllegalArgumentException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "conversationId 格式错误");
            }
            ChatConversation conversation = conversationService.getOwned(id, userId);
            if (!mode.equals(conversation.getMode())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "mode 与已有会话不一致");
            }
            return conversation;
        }
        String question = request.question();
        String title = question.length() > 50 ? question.substring(0, 50) : question;
        return conversationService.create(userId, mode, title, request.kbIds());
    }

    private Long currentUserId() {
        Object userId = StpUtil.getSession().get("userId");
        if (userId instanceof Number number) {
            return number.longValue();
        }
        return StpUtil.getLoginIdAsLong();
    }

    private String currentRole() {
        Object role = StpUtil.getSession().get("role");
        return role == null ? "" : role.toString();
    }

    private ServerSentEvent<String> sse(String event, String data) {
        return ServerSentEvent.<String>builder()
                .event(event)
                .data(data)
                .build();
    }

    private ServerSentEvent<String> error(int code, String message) {
        return sse("error", json(Map.of(
                "code", code,
                "message", message == null ? "请求失败" : message)));
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("JSON 序列化失败", e);
        }
    }

    public record UnifiedChatRequest(String mode, String conversationId, String question, List<Long> kbIds) {
    }
}
