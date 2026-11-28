package com.jiangwei.platform.conversation.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ConversationService {

    private static final Set<String> MODES = Set.of("DOC", "DATA", "BIZ");
    private static final Set<String> ROLES = Set.of("USER", "ASSISTANT");

    private final ChatConversationRepository conversationRepository;
    private final ConversationMessageRepository messageRepository;
    private final ObjectMapper objectMapper;

    @Transactional
    public ChatConversation create(Long userId, String mode, String title, List<Long> kbIds) {
        String normalized = mode == null ? "" : mode.trim().toUpperCase(Locale.ROOT);
        if (!MODES.contains(normalized)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "mode 必须是 DOC、DATA 或 BIZ");
        }
        ChatConversation conversation = new ChatConversation();
        conversation.setUserId(userId);
        conversation.setMode(normalized);
        conversation.setTitle(title == null || title.isBlank() ? null : title.trim());
        conversation.setKbIds(toJson(kbIds));
        return conversationRepository.save(conversation);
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
    }

    @Transactional
    public void delete(UUID conversationId, Long userId) {
        ChatConversation conversation = getOwned(conversationId, userId);
        conversation.setIsDeleted(true);
        conversationRepository.save(conversation);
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
