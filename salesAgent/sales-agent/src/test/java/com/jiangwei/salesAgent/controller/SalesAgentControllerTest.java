package com.jiangwei.salesAgent.controller;

import com.jiangwei.salesAgent.agent.SalesAgent;
import com.jiangwei.salesAgent.memory.MysqlChatMemoryStore;
import com.jiangwei.salesAgent.security.PermissionContextService;
import com.jiangwei.salesAgent.security.UserContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SalesAgentController 单元测试。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("SalesAgentController 测试")
class SalesAgentControllerTest {

    @Mock
    private SalesAgent salesAgent;

    @Mock
    private MysqlChatMemoryStore chatMemoryStore;

    @Mock
    private PermissionContextService permissionContextService;

    private SalesAgentController controller;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        UserContext.set(new UserContext.UserInfo(
                2L, "zhangwei", "SALES_REP", 1L, 2L));
        when(permissionContextService.scopedMemoryId(any(), anyString()))
                .thenAnswer(inv -> "u2:" + inv.getArgument(1));
        controller = new SalesAgentController(salesAgent, chatMemoryStore, permissionContextService);
    }

    @org.junit.jupiter.api.AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("chat: 正常返回 ChatResponse，durationMs >= 0")
    void testChat_Success() {
        ChatRequest request = new ChatRequest("session-001", "近6个月趋势");
        // chat 签名: (String sessionId, String message, String today)
        // 三个参数要么全部用 matcher，要么全部用具体值
        when(salesAgent.chat(eq("u2:session-001"), eq("近6个月趋势"), anyString()))
                .thenReturn("回复内容");

        ResponseEntity<ChatResponse> response = controller.chat(request);

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("session-001", response.getBody().sessionId());
        assertEquals("回复内容", response.getBody().reply());
        assertTrue(response.getBody().durationMs() >= 0);
        verify(salesAgent, times(1)).chat(
                eq("u2:session-001"),
                eq("近6个月趋势"),
                anyString());
    }

    @Test
    @DisplayName("clearSession: 成功返回清除消息")
    void testClearSession() {
        ResponseEntity<Map<String, String>> response =
                controller.clearSession("session-002");

        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertEquals("会话记忆已清除", response.getBody().get("message"));
        assertEquals("session-002", response.getBody().get("sessionId"));
        verify(chatMemoryStore, times(1)).deleteMessages("u2:session-002");
    }

    @Test
    @DisplayName("clearSession: 多次调用独立工作")
    void testClearSession_Multiple() {
        controller.clearSession("a");
        controller.clearSession("b");
        controller.clearSession("c");

        verify(chatMemoryStore, times(1)).deleteMessages("u2:a");
        verify(chatMemoryStore, times(1)).deleteMessages("u2:b");
        verify(chatMemoryStore, times(1)).deleteMessages("u2:c");
    }
}
