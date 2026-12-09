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
public class ApprovalController {

    private final ApprovalService service;

    @GetMapping("/pending")
    public ApiResponse<List<Map<String, Object>>> pending() {
        requireApprover();
        return ApiResponse.ok(service.pending());
    }

    @PostMapping("/{id}/action")
    public ApiResponse<Map<String, Object>> action(@PathVariable long id,
                                                   @RequestBody Map<String, String> body) {
        requireApprover();
        String role = String.valueOf(StpUtil.getSession().get("role"));
        return ApiResponse.ok(service.act(id,
                body.getOrDefault("decision", "APPROVED"),
                body.getOrDefault("comment", ""), role));
    }

    private void requireApprover() {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"ADMIN".equals(role) && !"MANAGEMENT".equals(role) && !"FINANCE".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "仅财务/管理层可审批");
        }
    }
}
