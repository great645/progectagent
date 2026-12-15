package com.jiangwei.ragkb.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.ragkb.entity.ChatMessage;
import com.jiangwei.ragkb.entity.ChatSession;
import com.jiangwei.ragkb.exception.BizException;
import com.jiangwei.ragkb.repository.ChatMessageRepository;
import com.jiangwei.ragkb.repository.ChatSessionRepository;
import com.jiangwei.ragkb.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class ChatSessionService {

    private final ChatSessionRepository sessionRepository;
    private final ChatMessageRepository messageRepository;
    private final ObjectMapper objectMapper;
    private final AuditLogService auditLogService;

    /** 最多保留的历史轮数（超出后截断旧消息） */
    private static final int MAX_HISTORY_ROUNDS = 5;

    /**
     * 获取已有会话，或创建新会话。
     */
    @Transactional
    public String getOrCreateSession(String sessionId, List<Long> kbIds) {
        Long currentUserId = UserContext.getUserId();
        if (currentUserId == null) {
            throw BizException.unauthorized("请先登录");
        }
        if (sessionId != null && !sessionId.isBlank()) {
            Optional<ChatSession> existing = sessionRepository.findById(sessionId);
            if (existing.isPresent()) {
                ChatSession s = existing.get();
                if (!Objects.equals(s.getUserId(), currentUserId) || Boolean.TRUE.equals(s.getIsDeleted())) {
                    throw BizException.forbidden("无权访问该会话");
                }
                List<Long> requestedKbIds = kbIds == null ? List.of() : kbIds.stream()
                        .filter(Objects::nonNull).distinct().toList();
                List<Long> boundKbIds = parseKbIds(s.getKbIds());
                if (!boundKbIds.isEmpty()) {
                    List<Long> outOfBinding = requestedKbIds.stream()
                            .filter(id -> !boundKbIds.contains(id)).toList();
                    if (!outOfBinding.isEmpty()) {
                        throw BizException.forbidden("本次请求的知识库超出会话绑定范围");
                    }
                } else if (!requestedKbIds.isEmpty()) {
                    s.setKbIds(requestedKbIds.toString());
                }
                s.setLastActiveAt(LocalDateTime.now());
                sessionRepository.save(s);
                return sessionId;
            }
            // 不存在的 sessionId 不复用，避免向孤儿/伪造会话写入消息
        }

        // 创建新会话
        ChatSession session = new ChatSession();
        session.setId(UUID.randomUUID().toString());
        session.setUserId(currentUserId);
        session.setKbIds(kbIds == null ? "[]" : kbIds.toString());
        session.setMessageCount(0);
        sessionRepository.save(session);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("message", "新建知识库对话会话");
        detail.put("kbIdCount", kbIds == null ? 0 : kbIds.size());
        auditLogService.logStrictAs(currentUserId, "CHAT_SESSION_CREATE", "chat_session",
                session.getId(), detail);

        log.info("[ChatSession] 新建会话：sessionId={}，userId={}",
                session.getId(), UserContext.getUserId());
        return session.getId();
    }

    /**
     * 保存一轮对话（用户问题 + 助手回答）。
     */
    @Transactional
    public void saveMessage(String sessionId, String question, String answer,
                             String sourcesJson, int latencyMs) {
        ChatSession session = sessionRepository.findById(sessionId)
                .orElseThrow(() -> BizException.notFound("会话不存在"));
        Long currentUserId = UserContext.getUserId();
        if (currentUserId == null || !Objects.equals(session.getUserId(), currentUserId)) {
            throw BizException.forbidden("无权访问该会话");
        }
        // 保存用户消息
        ChatMessage userMsg = new ChatMessage();
        userMsg.setSessionId(sessionId);
        userMsg.setRole("USER");
        userMsg.setContent(question);
        messageRepository.save(userMsg);

        // 保存助手回答
        ChatMessage assistantMsg = new ChatMessage();
        assistantMsg.setSessionId(sessionId);
        assistantMsg.setRole("ASSISTANT");
        assistantMsg.setContent(answer);
        assistantMsg.setSources(sourcesJson);
        assistantMsg.setLatencyMs(latencyMs);
        messageRepository.save(assistantMsg);

        // 更新会话消息数和活跃时间
        session.setMessageCount((session.getMessageCount() == null ? 0 : session.getMessageCount()) + 2);
        session.setLastActiveAt(LocalDateTime.now());
        if (session.getTitle() == null && question != null && !question.isEmpty()) {
            session.setTitle(question.substring(0, Math.min(50, question.length())));
        }
        sessionRepository.save(session);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("message", "保存知识库问答消息");
        detail.put("sessionId", sessionId);
        detail.put("userMessageId", userMsg.getId());
        detail.put("assistantMessageId", assistantMsg.getId());
        detail.put("questionLength", question == null ? 0 : question.length());
        detail.put("answerLength", answer == null ? 0 : answer.length());
        auditLogService.logStrictAs(currentUserId, "CHAT_MESSAGE_SAVE", "chat_session",
                sessionId, detail);
    }

    /**
     * 获取会话历史（用于多轮对话上下文）。
     * 最近 MAX_HISTORY_ROUNDS 轮，不含当前问题。
     */
    public List<ChatMessage> getHistory(String sessionId) {
        List<ChatMessage> all = messageRepository
                .findBySessionIdOrderByCreatedAtAsc(sessionId);

        // 取最近的 N 轮（N * 2 条消息：用户 + 助手）
        int maxMessages = MAX_HISTORY_ROUNDS * 2;
        if (all.size() > maxMessages) {
            all = all.subList(all.size() - maxMessages, all.size());
        }
        return all;
    }

    /** 兼容旧数据中 "[]"、"[1, 2]" 或 JSON 数组形式的 kbIds 字段。 */
    private List<Long> parseKbIds(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        String cleaned = raw.replace("[", "").replace("]", "").replace("\"", "").trim();
        if (cleaned.isEmpty()) {
            return List.of();
        }
        List<Long> result = new ArrayList<>();
        for (String part : cleaned.split(",")) {
            String token = part.trim();
            if (token.isEmpty()) continue;
            try {
                result.add(Long.parseLong(token));
            } catch (NumberFormatException ignored) {
                // 忽略非法历史数据片段，按未绑定/已绑定有效 id 处理
            }
        }
        return result.stream().distinct().toList();
    }
}
