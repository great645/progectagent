package com.jiangwei.ragkb.service;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.List;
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
}
