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
    public ApiResponse<List<Map<String, Object>>> center() {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"ADMIN".equals(role) && !"MANAGEMENT".equals(role) && !"FINANCE".equals(role)
                && !"SALES_MANAGER".equals(role) && !"HR".equals(role)
                && !"DEPT_MANAGER".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "无权查看审批中心");
        }
        return ApiResponse.ok(service.allForRole(role));
    }
}
