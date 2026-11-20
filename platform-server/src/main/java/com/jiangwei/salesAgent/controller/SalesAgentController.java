package com.jiangwei.salesAgent.controller;

import com.jiangwei.platform.sales.SalesAgentService;
import com.jiangwei.salesAgent.security.UserContext;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/agent")
@RequiredArgsConstructor
@Slf4j
public class SalesAgentController {

    private final SalesAgentService salesAgentService;

    @PostMapping("/chat")
    public ResponseEntity<ChatResponse> chat(@Valid @RequestBody ChatRequest request) {
        UserContext.UserInfo principal = requirePrincipal();
        String memoryId = scopedSessionId(principal, request.sessionId());
        long start = System.currentTimeMillis();

        String reply = salesAgentService.chat(memoryId, request.message(), principal);

        long duration = System.currentTimeMillis() - start;
        log.info("请求完成: sessionId={}, durationMs={}", request.sessionId(), duration);
        return ResponseEntity.ok(new ChatResponse(request.sessionId(), reply, duration));
    }

    @DeleteMapping("/session/{sessionId}")
    public ResponseEntity<Map<String, String>> clearSession(@PathVariable String sessionId) {
        UserContext.UserInfo principal = requirePrincipal();
        salesAgentService.clear(scopedSessionId(principal, sessionId));
        log.info("会话记忆已清除: sessionId={}", sessionId);
        return ResponseEntity.ok(Map.of("message", "会话记忆已清除", "sessionId", sessionId));
    }

    private UserContext.UserInfo requirePrincipal() {
        UserContext.UserInfo principal = UserContext.get();
        if (principal == null || principal.userId() == null) {
            throw new SecurityException("未登录或缺少销售身份，拒绝访问");
        }
        return principal;
    }

    private String scopedSessionId(UserContext.UserInfo user, String sessionId) {
        String sid = (sessionId == null || sessionId.isBlank()) ? "default" : sessionId;
        return "u" + user.userId() + ":" + sid;
    }
}
