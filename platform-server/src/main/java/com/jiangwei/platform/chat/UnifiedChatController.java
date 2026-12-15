package com.jiangwei.platform.chat;

import cn.dev33.satoken.stp.StpUtil;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiangwei.platform.conversation.entity.ChatConversation;
import com.jiangwei.platform.conversation.entity.ConversationMessage;
import com.jiangwei.platform.conversation.service.ConversationService;
import com.jiangwei.platform.sales.ChartCollector;
import com.jiangwei.platform.sales.SalesAgentService;
import com.jiangwei.ragkb.dto.KnowledgeBaseVO;
import com.jiangwei.ragkb.dto.RagResponse;
import com.jiangwei.ragkb.exception.BizException;
import com.jiangwei.ragkb.service.HybridRetrieverService;
import com.jiangwei.ragkb.service.KnowledgeBaseService;
import com.jiangwei.ragkb.service.PermissionService;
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
import java.time.Duration;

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

    /** 自动路由用：出现这些词优先走销售数据工具。 */
    private static final Set<String> SALES_KEYWORDS = Set.of(
            "销售", "订单", "客户", "产品", "大区", "业绩", "排名", "趋势",
            "销售额", "利润", "毛利率", "客单价", "退货", "退款", "预警",
            "同比", "环比", "top", "TOP", "本月", "上月", "上个月", "季度",
            "今年", "华东", "华南", "华北", "西南", "目标", "完成率");

    /** 文档意图优先词：避免“销售手册/退货政策”被误判为纯数据问题。 */
    private static final Set<String> DOC_KEYWORDS = Set.of(
            "手册", "制度", "政策", "流程", "规定", "文档", "知识库", "条款",
            "售后", "参数", "说明书", "资料", "依据", "怎么规定", "如何规定");

    /** 经营数据意图：财务/供应链/绩效/组织问题走统一数据 Agent。 */
    private static final Set<String> BUSINESS_KEYWORDS = Set.of(
            "财务", "营收", "收入", "成本", "利润", "毛利", "费用", "预算", "应收", "应付", "回款", "逾期",
            "绩效", "奖金", "工资", "评级", "目标达成", "供应链", "库存", "批次", "效期", "采购", "供应商",
            "组织", "员工", "岗位", "职称", "两票制", "预警", "终端");

    private final ConversationService conversationService;
    private final DocChatService docChatService;
    private final SalesAgentService salesAgentService;
    private final KnowledgeBaseService knowledgeBaseService;
    private final PermissionService permissionService;
    private final ObjectMapper objectMapper;

    @org.springframework.beans.factory.annotation.Value("${rag.stream.timeout-seconds:90}")
    private long streamTimeoutSeconds;

    @PostMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> stream(@RequestBody UnifiedChatRequest request) {
        Long userId = currentUserId();
        String role = currentRole();

        if (request.question() == null || request.question().isBlank()) {
            return Flux.just(error(400, "question 不能为空"));
        }

        String mode;
        try {
            mode = resolveMode(request.mode(), role, request.question());
        } catch (ResponseStatusException e) {
            return Flux.just(error(e.getStatusCode().value(), e.getReason()));
        }

        List<Long> kbIds = List.of();
        ChatConversation conversation;
        try {
            if (request.conversationId() != null && !request.conversationId().isBlank()) {
                UUID id;
                try {
                    id = UUID.fromString(request.conversationId());
                } catch (IllegalArgumentException e) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "conversationId 格式错误");
                }
                conversation = conversationService.getOwned(id, userId);
                if (!mode.equals(conversation.getMode())) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "mode 与已有会话不一致");
                }
                kbIds = resolveEffectiveKbIds(mode, request.kbIds(), conversation);
            } else {
                kbIds = resolveEffectiveKbIds(mode, request.kbIds(), null);
                String title = request.question().length() > 50
                        ? request.question().substring(0, 50) : request.question();
                conversation = conversationService.create(userId, mode, title,
                        "DOC".equals(mode) ? kbIds : null);
            }
        } catch (BizException e) {
            return Flux.just(error(e.getCode(), e.getMessage()));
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
                DocChatService.Prepared prepared = docChatService.prepare(request.question(), kbIds);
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
                List<Long> accessibleKbIds = knowledgeBaseService.listAccessible().stream()
                        .map(KnowledgeBaseVO::getId)
                        .toList();
                tokenFlux = salesAgentService.stream(conversation.getId().toString(),
                        request.question(), principal, chartCollector, accessibleKbIds);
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
                .timeout(Duration.ofSeconds(Math.max(5, streamTimeoutSeconds)))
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
                    if (isTimeout(ex)) {
                        return Flux.just(error(504, "回答生成超时，请稍后重试"));
                    }
                    return Flux.just(error(500, "生成失败，请稍后重试"));
                });
    }

    /**
     * 不传 mode 时自动路由：
     * - 财务/供应链/绩效/组织/终端等经营意图 -> DATA（业务角色）
     * - 明确销售意图 -> DATA（销售角色/ADMIN）
     * - 制度/手册类 -> DOC
     */
    private String resolveMode(String requested, String role, String question) {
        String normalized = requested == null ? "" : requested.trim().toUpperCase(Locale.ROOT);
        boolean salesRole = role.startsWith("SALES_");
        boolean admin = "ADMIN".equals(role);
        boolean businessRole = salesRole || admin || "FINANCE".equals(role)
                || "SUPPLY_CHAIN".equals(role) || "MANAGEMENT".equals(role);
        boolean canSales = salesRole || admin;

        if (!normalized.isEmpty() && !"AUTO".equals(normalized)) {
            if (!MODES.contains(normalized)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "mode 必须是 DOC / DATA / AUTO");
            }
            if ("DATA".equals(normalized)) {
                if (businessRole) return "DATA";
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "当前角色无权使用经营数据问数");
            }
            return "DOC";
        }

        boolean salesIntent = SALES_KEYWORDS.stream().anyMatch(question::contains);
        boolean businessIntent = BUSINESS_KEYWORDS.stream().anyMatch(question::contains);
        boolean docIntent = DOC_KEYWORDS.stream().anyMatch(question::contains);

        if (businessIntent && businessRole) return "DATA";
        if (salesIntent && canSales) return "DATA";
        if (docIntent) return "DOC";
        // 业务角色默认进入经营数据 Agent；知识库成员保持文档问答
        if (businessRole) return "DATA";
        return "DOC";
    }

    /**
     * 解析本次问答实际使用的知识库：
     * 1) 已有会话必须绑定在会话 kbIds 之内，禁止中途切换到未绑定 KB；
     * 2) 未指定时优先使用会话绑定 KB，其次使用当前用户可访问 KB；
     * 3) 对最终生效的每个 KB 重新做读权限校验（权限变化后立即生效）。
     */
    private List<Long> resolveEffectiveKbIds(String mode, List<Long> requested, ChatConversation conversation) {
        if (!"DOC".equals(mode)) {
            return List.of();
        }
        List<Long> requestedIds = requested == null ? List.of() : requested.stream()
                .filter(java.util.Objects::nonNull).distinct().toList();
        List<Long> bound = conversation == null ? List.of() : parseKbIds(conversation.getKbIds());
        if (!bound.isEmpty()) {
            List<Long> outOfBinding = requestedIds.stream()
                    .filter(id -> !bound.contains(id)).toList();
            if (!outOfBinding.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请求的知识库超出会话绑定范围");
            }
        }
        List<Long> ids;
        if (!requestedIds.isEmpty()) {
            ids = requestedIds;
        } else if (!bound.isEmpty()) {
            ids = bound;
        } else {
            ids = knowledgeBaseService.listAccessible().stream()
                    .map(KnowledgeBaseVO::getId)
                    .toList();
        }
        if (ids.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "当前没有可访问的知识库");
        }
        ids.forEach(permissionService::requireRead);
        return ids;
    }

    private List<Long> parseKbIds(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        String cleaned = raw.replace("[", "").replace("]", "").replace("\"", "").trim();
        if (cleaned.isEmpty()) return List.of();
        List<Long> result = new java.util.ArrayList<>();
        for (String part : cleaned.split(",")) {
            try {
                result.add(Long.parseLong(part.trim()));
            } catch (NumberFormatException ignored) {
                // 忽略损坏的历史绑定项
            }
        }
        return result.stream().distinct().toList();
    }

    private boolean isTimeout(Throwable e) {
        Throwable current = e;
        while (current != null) {
            if (current instanceof java.util.concurrent.TimeoutException
                    || current.getClass().getSimpleName().contains("Timeout")
                    || (current.getMessage() != null
                    && current.getMessage().toLowerCase().contains("timeout"))) {
                return true;
            }
            current = current.getCause();
        }
        return false;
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
