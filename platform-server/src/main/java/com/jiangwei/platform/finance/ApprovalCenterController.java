package com.jiangwei.platform.finance;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/approvals")
@RequiredArgsConstructor
public class ApprovalCenterController {

    private final ApprovalCenterService service;

    @GetMapping("/center")
    public ApiResponse<List<Map<String, Object>>> center(
            @RequestParam(required = false) String view,
            @RequestParam(required = false) String source,
            @RequestParam(required = false) String status) {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"ADMIN".equals(role) && !"MANAGEMENT".equals(role) && !"FINANCE".equals(role)
                && !"SALES_MANAGER".equals(role) && !"SALES_DIRECTOR".equals(role) && !"HR".equals(role)
                && !"DEPT_MANAGER".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "无权查看审批中心");
        }
        Long userId = null;
        try {
            userId = StpUtil.getLoginIdAsLong();
        } catch (Exception ignored) {
            // 无登录上下文时仅按角色展示，canApprove 由 ADMIN 兜底
        }
        return ApiResponse.ok(service.allForRole(role, userId, view, source, status));
    }
}
