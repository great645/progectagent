package com.jiangwei.platform.finance;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/finance/bonus")
@RequiredArgsConstructor
public class BonusWorkflowController {

    private final BonusWorkflowService service;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview(
            @RequestParam(defaultValue = "2026-11") String month,
            @RequestParam(defaultValue = "2026") int year) {
        requireBusiness();
        return ApiResponse.ok(service.overview(month, year));
    }

    @PostMapping("/monthly/generate")
    public ApiResponse<Map<String, Object>> generateMonthly(@RequestParam(defaultValue = "2026-11") String month) {
        requireFinance();
        return ApiResponse.ok(service.generateMonthly(month));
    }

    @PostMapping("/annual/generate")
    public ApiResponse<Map<String, Object>> generateAnnual(@RequestParam(defaultValue = "2026") int year) {
        requireFinance();
        return ApiResponse.ok(service.generateAnnual(year));
    }

    @PostMapping("/ratings")
    public ApiResponse<Map<String, Object>> createRating(@RequestBody Map<String, Object> body) {
        requireBusiness();
        return ApiResponse.ok(service.createRating(body));
    }

    @PostMapping("/ratings/{id}/dept-approve")
    public ApiResponse<Map<String, Object>> deptApproveRating(@PathVariable long id) {
        requireDeptManager();
        return ApiResponse.ok(service.approveRating(id, "DEPT"));
    }

    @PostMapping("/ratings/{id}/finance-approve")
    public ApiResponse<Map<String, Object>> financeApproveRating(@PathVariable long id) {
        requireFinance();
        return ApiResponse.ok(service.approveRating(id, "FINANCE"));
    }

    @PostMapping("/annual/{id}/dept-approve")
    public ApiResponse<Map<String, Object>> deptApproveAnnual(@PathVariable long id) {
        requireDeptManager();
        return ApiResponse.ok(service.approveAnnual(id, "DEPT"));
    }

    @PostMapping("/annual/{id}/finance-approve")
    public ApiResponse<Map<String, Object>> financeApproveAnnual(@PathVariable long id) {
        requireFinance();
        return ApiResponse.ok(service.approveAnnual(id, "FINANCE"));
    }

    @PostMapping("/annual/{id}/management-approve")
    public ApiResponse<Map<String, Object>> managementApproveAnnual(@PathVariable long id) {
        requireManagement();
        return ApiResponse.ok(service.approveAnnual(id, "MANAGEMENT"));
    }

    private void requireBusiness() {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"FINANCE".equals(role) && !"MANAGEMENT".equals(role) && !"ADMIN".equals(role)
                && !role.startsWith("SALES_")) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "无权查看绩效奖金");
        }
    }

    private void requireFinance() {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"FINANCE".equals(role) && !"ADMIN".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "仅财务可执行该操作");
        }
    }

    private void requireDeptManager() {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"SALES_MANAGER".equals(role) && !"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "仅部门主管可审批");
        }
    }

    private void requireManagement() {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "仅管理层可审批");
        }
    }
}
