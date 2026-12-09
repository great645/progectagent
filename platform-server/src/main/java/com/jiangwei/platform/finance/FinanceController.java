package com.jiangwei.platform.finance;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/finance")
@RequiredArgsConstructor
public class FinanceController {

    private final FinanceService service;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview(
            @RequestParam(defaultValue = "2026-11") String month) {
        requireFinanceRead();
        return ApiResponse.ok(service.overview(month));
    }

    @PostMapping("/payroll-adjustments/{id}/approve")
    public ApiResponse<Map<String, Object>> approvePayroll(@PathVariable long id) {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"FINANCE".equals(role) && !"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "仅财务/管理层可审批工资调整");
        }
        return ApiResponse.ok(service.approvePayroll(id));
    }

    private void requireFinanceRead() {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"FINANCE".equals(role) && !"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "无权查看财务数据");
        }
    }
}
