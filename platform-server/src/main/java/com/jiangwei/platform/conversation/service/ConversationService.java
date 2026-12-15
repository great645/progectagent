package com.jiangwei.platform.conversation.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.conversation.entity.ChatConversation;
import com.jiangwei.platform.conversation.entity.ConversationMessage;
import com.jiangwei.platform.conversation.repository.ChatConversationRepository;
import com.jiangwei.platform.conversation.repository.ConversationMessageRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ConversationService {

    private static final Set<String> MODES = Set.of("DOC", "DATA");
    private static final Set<String> ROLES = Set.of("USER", "ASSISTANT");

    private final ChatConversationRepository conversationRepository;
    private final ConversationMessageRepository messageRepository;
    private final ObjectMapper objectMapper;
    private final AuditLogService auditLogService;

    @Transactional
    public ChatConversation create(Long userId, String mode, String title, List<Long> kbIds) {
        String normalized = mode == null ? "" : mode.trim().toUpperCase(Locale.ROOT);
        if (!MODES.contains(normalized)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "mode 必须是 DOC 或 DATA");
        }
        ChatConversation conversation = new ChatConversation();
        conversation.setUserId(userId);
        conversation.setMode(normalized);
        conversation.setTitle(title == null || title.isBlank() ? null : title.trim());
        conversation.setKbIds(toJson(kbIds));
        ChatConversation saved = conversationRepository.save(conversation);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("message", "创建对话");
        detail.put("mode", normalized);
        detail.put("kbIdCount", kbIds == null ? 0 : kbIds.size());
        auditLogService.logStrictAs(userId, "CONVERSATION_CREATE", "conversation", saved.getId(), detail);
        return saved;
    }

    public List<ChatConversation> list(Long userId) {
        return conversationRepository.findByUserIdAndIsDeletedFalseOrderByLastActiveAtDesc(userId);
    }

    public ChatConversation getOwned(UUID conversationId, Long userId) {
        return conversationRepository.findByIdAndUserIdAndIsDeletedFalse(conversationId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在"));
    }

    public List<ConversationMessage> messages(UUID conversationId, Long userId) {
        getOwned(conversationId, userId);
        return messageRepository.findByConversationIdOrderByCreatedAtAsc(conversationId);
    }

    @Transactional
    public ConversationMessage append(UUID conversationId, Long userId, String role,
                                       String content, String sources, String chart, Integer latencyMs) {
        ChatConversation conversation = getOwned(conversationId, userId);
        String normalizedRole = role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
        if (!ROLES.contains(normalizedRole)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "role 必须是 USER 或 ASSISTANT");
        }
        ConversationMessage message = new ConversationMessage();
        message.setConversationId(conversation.getId());
        message.setRole(normalizedRole);
        message.setContent(content == null ? "" : content);
        message.setSources(sources);
        message.setChart(chart);
        message.setLatencyMs(latencyMs);
        ConversationMessage saved = messageRepository.save(message);

        conversation.setMessageCount((conversation.getMessageCount() == null ? 0 : conversation.getMessageCount()) + 1);
        conversation.setLastActiveAt(LocalDateTime.now());
        if (conversation.getTitle() == null && "USER".equals(normalizedRole) && content != null && !content.isBlank()) {
            conversation.setTitle(content.substring(0, Math.min(50, content.length())));
        }
        conversationRepository.save(conversation);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("message", "追加对话消息");
        detail.put("conversationId", conversation.getId().toString());
        detail.put("messageId", saved.getId());
        detail.put("role", normalizedRole);
        detail.put("contentLength", content == null ? 0 : content.length());
        auditLogService.logStrictAs(userId, "CONVERSATION_MESSAGE_APPEND", "conversation_message",
                saved.getId(), detail);
        return saved;
    }

    @Transactional
    public void feedback(Long messageId, Long userId, Short feedback) {
        if (feedback == null || (feedback != 1 && feedback != -1)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "feedback 只能是 1 或 -1");
        }
        ConversationMessage message = messageRepository.findById(messageId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "消息不存在"));
        getOwned(message.getConversationId(), userId);
        message.setFeedback(feedback);
        messageRepository.save(message);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("message", "对话消息反馈");
        detail.put("messageId", messageId);
        detail.put("feedback", feedback);
        auditLogService.logStrictAs(userId, "CONVERSATION_FEEDBACK", "conversation_message",
                messageId, detail);
    }

    @Transactional
    public void delete(UUID conversationId, Long userId) {
        ChatConversation conversation = getOwned(conversationId, userId);
        conversation.setIsDeleted(true);
        conversationRepository.save(conversation);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("message", "删除对话");
        detail.put("conversationId", conversationId.toString());
        auditLogService.logStrictAs(userId, "CONVERSATION_DELETE", "conversation",
                conversationId, detail);
    }

    private String toJson(List<Long> kbIds) {
        if (kbIds == null || kbIds.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(kbIds);
        } catch (JsonProcessingException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "kbIds 格式错误");
        }
    }
}
