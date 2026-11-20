package com.jiangwei.salesAgent.controller;

import com.jiangwei.salesAgent.agent.SalesAgent;
import com.jiangwei.salesAgent.memory.MysqlChatMemoryStore;
import com.jiangwei.salesAgent.security.PermissionContextService;
import com.jiangwei.salesAgent.security.UserContext;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

@RestController
@RequestMapping("/agent")
@RequiredArgsConstructor
@Slf4j
public class SalesAgentController {

    private final SalesAgent salesAgent;
    private final MysqlChatMemoryStore chatMemoryStore;
    private final PermissionContextService permissionContextService;

    @PostMapping("/chat")
    public ResponseEntity<ChatResponse> chat(@Valid @RequestBody ChatRequest request) {
        log.info("接收请求: sessionId={}, message={}", request.sessionId(), request.message());
        long start = System.currentTimeMillis();

        String memoryId = scopedSessionId(request.sessionId());
        String reply = salesAgent.chat(memoryId, request.message(), LocalDate.now().toString());

        long duration = System.currentTimeMillis() - start;
        log.info("请求完成: sessionId={}, durationMs={}", request.sessionId(), duration);

        return ResponseEntity.ok(new ChatResponse(request.sessionId(), reply, duration));
    }

    @DeleteMapping("/session/{sessionId}")
    public ResponseEntity<Map<String, String>> clearSession(@PathVariable String sessionId) {
        // 只允许清理当前登录用户自己的会话，防止通过 sessionId 删除他人记忆
        chatMemoryStore.deleteMessages(scopedSessionId(sessionId));
        log.info("会话记忆已清除: sessionId={}", sessionId);
        return ResponseEntity.ok(Map.of("message", "会话记忆已清除", "sessionId", sessionId));
    }

    /**
     * 服务端为用户会话加上 userId 前缀，既隔离对话记忆，也为工具线程解析权限提供身份。
     */
    private String scopedSessionId(String sessionId) {
        return permissionContextService.scopedMemoryId(UserContext.get(), sessionId);
    }
}
