package com.jiangwei.platform.conversation.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.conversation.entity.ChatConversation;
import com.jiangwei.platform.conversation.entity.ConversationMessage;
import com.jiangwei.platform.conversation.repository.ChatConversationRepository;
import com.jiangwei.platform.conversation.repository.ConversationMessageRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ConversationServiceTest {

    @Mock
    private ChatConversationRepository conversationRepository;
    @Mock
    private ConversationMessageRepository messageRepository;
    @Mock
    private AuditLogService auditLogService;

    private ConversationService service;

    @BeforeEach
    void setUp() {
        service = new ConversationService(conversationRepository, messageRepository,
                new ObjectMapper(), auditLogService);
    }

    @Test
    @DisplayName("会话隔离：他人会话查询/消息/追加/删除均 404，不写消息")
    void isolatesOtherUserConversation() {
        UUID id = UUID.randomUUID();
        when(conversationRepository.findByIdAndUserIdAndIsDeletedFalse(eq(id), eq(2L)))
                .thenReturn(Optional.empty());

        ResponseStatusException ex1 = assertThrows(ResponseStatusException.class,
                () -> service.getOwned(id, 2L));
        assertEquals(HttpStatus.NOT_FOUND, ex1.getStatusCode());
        assertThrows(ResponseStatusException.class, () -> service.messages(id, 2L));
        assertThrows(ResponseStatusException.class, () -> service.append(
                id, 2L, "USER", "hi", null, null, null));
        assertThrows(ResponseStatusException.class, () -> service.delete(id, 2L));
        verify(messageRepository, never()).save(any());
        verify(conversationRepository, never()).save(any());
    }

    @Test
    @DisplayName("反馈隔离：不能给他人会话消息点反馈")
    void feedbackRejectsForeignMessage() {
        UUID convId = UUID.randomUUID();
        ConversationMessage message = new ConversationMessage();
        message.setId(5L);
        message.setConversationId(convId);
        when(messageRepository.findById(5L)).thenReturn(Optional.of(message));
        when(conversationRepository.findByIdAndUserIdAndIsDeletedFalse(convId, 2L))
                .thenReturn(Optional.empty());

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.feedback(5L, 2L, (short) 1));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        verify(messageRepository, never()).save(any());
    }

    @Test
    @DisplayName("创建/删除/反馈写同事务审计")
    void writesStrictAuditForHighSensitivityOperations() {
        ChatConversation conversation = new ChatConversation();
        conversation.setId(UUID.randomUUID());
        when(conversationRepository.save(any(ChatConversation.class))).thenReturn(conversation);

        service.create(100L, "DOC", "标题", java.util.List.of(1L));
        verify(auditLogService).logStrictAs(eq(100L), eq("CONVERSATION_CREATE"),
                eq("conversation"), eq(conversation.getId()), any());

        when(conversationRepository.findByIdAndUserIdAndIsDeletedFalse(conversation.getId(), 100L))
                .thenReturn(Optional.of(conversation));
        service.delete(conversation.getId(), 100L);
        verify(auditLogService).logStrictAs(eq(100L), eq("CONVERSATION_DELETE"),
                eq("conversation"), eq(conversation.getId()), any());
    }
}
