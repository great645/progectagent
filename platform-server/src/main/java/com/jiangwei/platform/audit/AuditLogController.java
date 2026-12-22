package com.jiangwei.platform.audit;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/audit")
@RequiredArgsConstructor
public class AuditLogController {

    private final AuditLogService service;

    @GetMapping("/logs")
    public ApiResponse<List<Map<String, Object>>> logs(
            @RequestParam(defaultValue = "200") int limit, @RequestParam(defaultValue = "") String businessKey) {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"ADMIN".equals(role) && !"MANAGEMENT".equals(role) && !"HR".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "仅管理员/管理层可查看操作日志");
        }
        return ApiResponse.ok(service.recent(limit, businessKey.trim()));
    }
}
