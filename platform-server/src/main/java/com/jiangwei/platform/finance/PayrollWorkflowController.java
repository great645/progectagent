package com.jiangwei.platform.finance;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/finance/payroll")
@RequiredArgsConstructor
public class PayrollWorkflowController {

    private final PayrollWorkflowService service;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview(@RequestParam(defaultValue = "2026-11") String month) {
        requireFinance();
        return ApiResponse.ok(service.overview(month));
    }

    @GetMapping("/adjustments")
    public ApiResponse<List<Map<String, Object>>> adjustments() {
        requireFinance();
        return ApiResponse.ok(service.adjustments());
    }

    @PostMapping("/adjustments")
    public ApiResponse<Map<String, Object>> createAdjustment(@RequestBody Map<String, Object> body) {
        requireFinance();
        return ApiResponse.ok(service.createAdjustment(body));
    }

    @PostMapping("/adjustments/{id}/finance-approve")
    public ApiResponse<Map<String, Object>> financeApprove(@PathVariable long id) {
        requireFinance();
        return ApiResponse.ok(service.financeApproveAdjustment(id));
    }

    @PostMapping("/adjustments/{id}/management-approve")
    public ApiResponse<Map<String, Object>> managementApprove(@PathVariable long id) {
        requireManagement();
        return ApiResponse.ok(service.managementApproveAdjustment(id));
    }

    @GetMapping("/candidates")
    public ApiResponse<List<Map<String, Object>>> candidates(
            @RequestParam(defaultValue = "2026-11") String month) {
        requireFinance();
        return ApiResponse.ok(service.candidates(month));
    }

    @PostMapping("/batches")
    public ApiResponse<Map<String, Object>> createBatch(@RequestParam(defaultValue = "2026-11") String month) {
        requireFinance();
        return ApiResponse.ok(service.createBatch(month));
    }

    @GetMapping("/batches")
    public ApiResponse<List<Map<String, Object>>> batches() {
        requireFinance();
        return ApiResponse.ok(service.batches());
    }

    @GetMapping("/batches/{id}")
    public ApiResponse<Map<String, Object>> batch(@PathVariable long id) {
        requireFinance();
        return ApiResponse.ok(service.batchDetail(id));
    }

    @PostMapping("/batches/{id}/submit")
    public ApiResponse<Map<String, Object>> submit(@PathVariable long id) {
        requireFinance();
        return ApiResponse.ok(service.submitBatch(id));
    }

    @PostMapping("/batches/{id}/finance-approve")
    public ApiResponse<Map<String, Object>> approveBatch(@PathVariable long id) {
        requireFinance();
        return ApiResponse.ok(service.financeApproveBatch(id));
    }

    @PostMapping("/batches/{id}/dispatch")
    public ApiResponse<Map<String, Object>> dispatch(@PathVariable long id) {
        requireFinance();
        return ApiResponse.ok(service.dispatchBatch(id));
    }

    private void requireFinance() {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"FINANCE".equals(role) && !"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "仅财务/管理层可操作工资流程");
        }
    }

    private void requireManagement() {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "仅管理层可审批工资调整");
        }
    }
}
