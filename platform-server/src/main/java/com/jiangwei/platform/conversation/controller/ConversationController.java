package com.jiangwei.platform.conversation.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.platform.conversation.entity.ChatConversation;
import com.jiangwei.platform.conversation.entity.ConversationMessage;
import com.jiangwei.platform.conversation.service.ConversationService;
import com.jiangwei.ragkb.dto.ApiResponse;
import com.jiangwei.ragkb.dto.KnowledgeBaseVO;
import com.jiangwei.ragkb.exception.BizException;
import com.jiangwei.ragkb.service.KnowledgeBaseService;
import com.jiangwei.ragkb.service.PermissionService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

/**
 * 统一会话/消息接口。P4 起 DOC 与 DATA 共用。
 */
@RestController
@RequestMapping("/api/v1/chat")
@RequiredArgsConstructor
public class ConversationController {

    private final ConversationService conversationService;
    private final PermissionService permissionService;
    private final KnowledgeBaseService knowledgeBaseService;

    @GetMapping("/conversations")
    public ApiResponse<List<ChatConversation>> list() {
        return ApiResponse.ok(conversationService.list(currentUserId()));
    }

    @PostMapping("/conversations")
    public ApiResponse<ChatConversation> create(@RequestBody CreateRequest request) {
        List<Long> kbIds = request.kbIds();
        if ("DOC".equalsIgnoreCase(request.mode() == null ? "" : request.mode().trim())) {
            if (kbIds == null || kbIds.isEmpty()) {
                kbIds = knowledgeBaseService.listAccessible().stream()
                        .map(KnowledgeBaseVO::getId)
                        .toList();
            }
            if (kbIds.isEmpty()) {
                throw BizException.badRequest("当前没有可访问的知识库");
            }
            if (kbIds.stream().anyMatch(java.util.Objects::isNull)) {
                throw BizException.badRequest("kbIds 包含非法值");
            }
            kbIds = kbIds.stream().distinct().toList();
            kbIds.forEach(permissionService::requireRead);
        } else {
            kbIds = null;
        }
        return ApiResponse.ok(conversationService.create(
                currentUserId(), request.mode(), request.title(), kbIds));
    }

    @GetMapping("/conversations/{id}")
    public ApiResponse<ChatConversation> get(@PathVariable UUID id) {
        return ApiResponse.ok(conversationService.getOwned(id, currentUserId()));
    }

    @GetMapping("/conversations/{id}/messages")
    public ApiResponse<List<ConversationMessage>> messages(@PathVariable UUID id) {
        return ApiResponse.ok(conversationService.messages(id, currentUserId()));
    }

    @PostMapping("/conversations/{id}/messages")
    public ApiResponse<ConversationMessage> append(@PathVariable UUID id,
                                                   @RequestBody AppendRequest request) {
        // 客户端只能追加 USER 消息，禁止伪造 ASSISTANT 角色、sources 或 chart
        return ApiResponse.ok(conversationService.append(
                id, currentUserId(), "USER", request.content(),
                null, null, null));
    }

    @DeleteMapping("/conversations/{id}")
    public ApiResponse<Void> delete(@PathVariable UUID id) {
        conversationService.delete(id, currentUserId());
        return ApiResponse.ok(null);
    }

    @PostMapping("/messages/{messageId}/feedback")
    public ApiResponse<Void> feedback(@PathVariable Long messageId,
                                      @RequestBody FeedbackRequest request) {
        conversationService.feedback(messageId, currentUserId(), request.feedback());
        return ApiResponse.ok(null);
    }

    private Long currentUserId() {
        Object userId = StpUtil.getSession().get("userId");
        if (userId instanceof Number number) {
            return number.longValue();
        }
        return StpUtil.getLoginIdAsLong();
    }

    public record CreateRequest(String mode, String title, List<Long> kbIds) {
    }

    public record AppendRequest(String role, String content, String sources, String chart, Integer latencyMs) {
    }

    public record FeedbackRequest(Short feedback) {
    }
}
