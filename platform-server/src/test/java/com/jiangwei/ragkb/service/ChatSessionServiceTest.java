package com.jiangwei.ragkb.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.ragkb.entity.ChatMessage;
import com.jiangwei.ragkb.entity.ChatSession;
import com.jiangwei.ragkb.repository.ChatMessageRepository;
import com.jiangwei.ragkb.repository.ChatSessionRepository;
import com.jiangwei.ragkb.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ChatSessionService 单元测试。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ChatSessionService 测试")
class ChatSessionServiceTest {

    @Mock
    private ChatSessionRepository sessionRepository;
    @Mock
    private ChatMessageRepository messageRepository;
    @Mock
    private AuditLogService auditLogService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @InjectMocks
    private ChatSessionService sessionService;

    @BeforeEach
    void setUp() {
        UserContext.set(100L, "TECH", "MEMBER");
        sessionService = new ChatSessionService(sessionRepository, messageRepository, objectMapper, auditLogService);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    // ==================== getOrCreateSession 测试 ====================

    @Test
    @DisplayName("getOrCreateSession: sessionId为null时创建新会话")
    void testGetOrCreateSession_New() {
        when(sessionRepository.save(any(ChatSession.class))).thenAnswer(inv -> {
            ChatSession s = inv.getArgument(0);
            if (s.getId() == null) s.setId("new-uuid-123");
            return s;
        });

        String result = sessionService.getOrCreateSession(null, List.of(1L, 2L));

        assertNotNull(result);
        verify(sessionRepository, times(1)).save(any(ChatSession.class));
    }

    @Test
    @DisplayName("getOrCreateSession: sessionId为空白字符串时创建新会话")
    void testGetOrCreateSession_Blank() {
        when(sessionRepository.save(any(ChatSession.class))).thenAnswer(inv -> {
            ChatSession s = inv.getArgument(0);
            s.setId("new-uuid-456");
            return s;
        });

        String result = sessionService.getOrCreateSession("   ", List.of(1L));

        assertNotNull(result);
        verify(sessionRepository).save(any(ChatSession.class));
    }

    @Test
    @DisplayName("getOrCreateSession: 已有sessionId且会话存在，更新活跃时间并复用")
    void testGetOrCreateSession_Existing() {
        ChatSession existing = new ChatSession();
        existing.setId("existing-1");
        existing.setUserId(100L);
        when(sessionRepository.findById("existing-1")).thenReturn(Optional.of(existing));

        String result = sessionService.getOrCreateSession("existing-1", List.of(1L));

        assertEquals("existing-1", result);
        verify(sessionRepository).save(any(ChatSession.class));
    }

    @Test
    @DisplayName("getOrCreateSession: 有sessionId但会话不存在，不复用伪造id而是新建会话")
    void testGetOrCreateSession_NotFound() {
        when(sessionRepository.findById("ghost")).thenReturn(Optional.empty());
        when(sessionRepository.save(any(ChatSession.class))).thenAnswer(inv -> {
            ChatSession s = inv.getArgument(0);
            return s;
        });

        String result = sessionService.getOrCreateSession("ghost", List.of(1L));

        assertNotNull(result);
        assertTrue(!result.equals("ghost"));
        verify(sessionRepository, times(1)).save(any(ChatSession.class));
    }

    @Test
    @DisplayName("P0 getOrCreateSession: 禁止复用/续写他人会话")
    void testGetOrCreateSession_ForeignSessionForbidden() {
        ChatSession existing = new ChatSession();
        existing.setId("other-user-session");
        existing.setUserId(999L);
        when(sessionRepository.findById("other-user-session")).thenReturn(Optional.of(existing));

        com.jiangwei.ragkb.exception.BizException ex = assertThrows(
                com.jiangwei.ragkb.exception.BizException.class,
                () -> sessionService.getOrCreateSession("other-user-session", List.of(1L)));
        assertEquals(403, ex.getCode());
        verify(sessionRepository, never()).save(any(ChatSession.class));
    }

    // ==================== saveMessage 测试 ====================

    @Test
    @DisplayName("saveMessage: 保存USER和ASSISTANT两条消息")
    void testSaveMessage() {
        ChatSession session = new ChatSession();
        session.setId("s1");
        session.setUserId(100L);
        session.setMessageCount(0);
        when(sessionRepository.findById("s1")).thenReturn(Optional.of(session));

        sessionService.saveMessage("s1", "什么是年假？", "年假是...", "[]", 1500);

        verify(messageRepository, times(2)).save(any(ChatMessage.class));
    }

    @Test
    @DisplayName("saveMessage: 会话messageCount递增2")
    void testSaveMessage_CountIncrement() {
        ChatSession session = new ChatSession();
        session.setId("s1");
        session.setUserId(100L);
        session.setMessageCount(2);
        when(sessionRepository.findById("s1")).thenReturn(Optional.of(session));

        sessionService.saveMessage("s1", "q", "a", "[]", 100);

        assertEquals(4, session.getMessageCount());
        verify(sessionRepository).save(session);
    }

    @Test
    @DisplayName("saveMessage: 第一条消息作为会话标题")
    void testSaveMessage_FirstQuestionAsTitle() {
        ChatSession session = new ChatSession();
        session.setId("s1");
        session.setUserId(100L);
        session.setMessageCount(0);
        session.setTitle(null);
        when(sessionRepository.findById("s1")).thenReturn(Optional.of(session));

        sessionService.saveMessage("s1", "什么是年假？", "回答", "[]", 100);

        assertEquals("什么是年假？", session.getTitle());
    }

    @Test
    @DisplayName("saveMessage: 标题超过50字自动截断")
    void testSaveMessage_TitleTruncated() {
        ChatSession session = new ChatSession();
        session.setId("s1");
        session.setUserId(100L);
        session.setMessageCount(0);
        when(sessionRepository.findById("s1")).thenReturn(Optional.of(session));

        String longQuestion = "a".repeat(80);
        sessionService.saveMessage("s1", longQuestion, "a", "[]", 100);

        assertEquals(50, session.getTitle().length());
    }

    @Test
    @DisplayName("saveMessage: 已有标题不覆盖")
    void testSaveMessage_KeepExistingTitle() {
        ChatSession session = new ChatSession();
        session.setId("s1");
        session.setUserId(100L);
        session.setMessageCount(0);
        session.setTitle("已有标题");
        when(sessionRepository.findById("s1")).thenReturn(Optional.of(session));

        sessionService.saveMessage("s1", "新问题", "新回答", "[]", 100);

        assertEquals("已有标题", session.getTitle());
    }

    @Test
    @DisplayName("P0 saveMessage: 会话不存在时拒绝写入")
    void testSaveMessage_SessionNotFound() {
        when(sessionRepository.findById("ghost")).thenReturn(Optional.empty());

        assertThrows(com.jiangwei.ragkb.exception.BizException.class,
                () -> sessionService.saveMessage("ghost", "q", "a", "[]", 100));
        verify(messageRepository, never()).save(any(ChatMessage.class));
        verify(sessionRepository, never()).save(any(ChatSession.class));
    }

    @Test
    @DisplayName("P0 saveMessage: 禁止向他人会话追加消息")
    void testSaveMessage_ForeignSessionForbidden() {
        ChatSession session = new ChatSession();
        session.setId("s1");
        session.setUserId(999L);
        when(sessionRepository.findById("s1")).thenReturn(Optional.of(session));

        com.jiangwei.ragkb.exception.BizException ex = assertThrows(
                com.jiangwei.ragkb.exception.BizException.class,
                () -> sessionService.saveMessage("s1", "q", "a", "[]", 100));
        assertEquals(403, ex.getCode());
        verify(messageRepository, never()).save(any(ChatMessage.class));
    }

    // ==================== getHistory 测试 ====================

    @Test
    @DisplayName("getHistory: 消息数<=10时返回全部")
    void testGetHistory_UnderLimit() {
        List<ChatMessage> msgs = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ChatMessage m = new ChatMessage();
            m.setId((long) i);
            msgs.add(m);
        }
        when(messageRepository.findBySessionIdOrderByCreatedAtAsc("s1")).thenReturn(msgs);

        List<ChatMessage> result = sessionService.getHistory("s1");

        assertEquals(5, result.size());
    }

    @Test
    @DisplayName("getHistory: 消息数>10时只取最近10条")
    void testGetHistory_OverLimit() {
        List<ChatMessage> msgs = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            ChatMessage m = new ChatMessage();
            m.setId((long) i);
            msgs.add(m);
        }
        when(messageRepository.findBySessionIdOrderByCreatedAtAsc("s1")).thenReturn(msgs);

        List<ChatMessage> result = sessionService.getHistory("s1");

        assertEquals(10, result.size());
        // 应该是最后10条
        assertEquals(10L, result.get(0).getId());
        assertEquals(19L, result.get(9).getId());
    }

    @Test
    @DisplayName("getHistory: 消息为空时返回空列表")
    void testGetHistory_Empty() {
        when(messageRepository.findBySessionIdOrderByCreatedAtAsc("s1"))
                .thenReturn(List.of());

        List<ChatMessage> result = sessionService.getHistory("s1");

        assertTrue(result.isEmpty());
    }
}
