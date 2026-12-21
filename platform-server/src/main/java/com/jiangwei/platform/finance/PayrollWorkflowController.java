package com.jiangwei.platform.finance;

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
    public ApiResponse<Map<String, Object>> overview(@RequestParam(required = false) String month) {
        requireRead();
        return ApiResponse.ok(service.overview(month));
    }

    @GetMapping("/payment-schedule")
    public ApiResponse<Map<String, Object>> paymentSchedule(@RequestParam(required = false) String month) {
        requireRead();
        return ApiResponse.ok(service.paymentSchedule(month));
    }

    @GetMapping("/adjustments")
    public ApiResponse<List<Map<String, Object>>> adjustments(@RequestParam(required = false) String month) {
        requireRead();
        return ApiResponse.ok(service.adjustments(month));
    }

    @PostMapping("/adjustments")
    public ApiResponse<Map<String, Object>> createAdjustment(@RequestBody Map<String, Object> body) {
        requireFinanceWrite();
        return ApiResponse.ok(service.createAdjustment(body));
    }

    @PostMapping("/adjustments/{id}/submit")
    public ApiResponse<Map<String, Object>> submitAdjustment(@PathVariable long id) {
        requireFinanceWrite();
        return ApiResponse.ok(service.submitAdjustment(id));
    }

    @PostMapping("/adjustments/{id}/finance-approve")
    public ApiResponse<Map<String, Object>> financeApprove(@PathVariable long id) {
        requireFinanceWrite();
        return ApiResponse.ok(service.financeApproveAdjustment(id));
    }

    @PostMapping("/adjustments/{id}/finance-reject")
    public ApiResponse<Map<String, Object>> financeReject(@PathVariable long id,
                                                          @RequestBody(required = false) Map<String, Object> body) {
        requireFinanceWrite();
        return ApiResponse.ok(service.financeRejectAdjustment(id, reason(body)));
    }

    /** 直属上级节点：审批权限由 service 按预期审批人/员工校验，ADMIN 可兜底并审计。 */
    @PostMapping("/adjustments/{id}/direct-approve")
    public ApiResponse<Map<String, Object>> directApprove(@PathVariable long id) {
        return ApiResponse.ok(service.directApproveAdjustment(id));
    }

    @PostMapping("/adjustments/{id}/direct-reject")
    public ApiResponse<Map<String, Object>> directReject(@PathVariable long id,
                                                         @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(service.directRejectAdjustment(id, reason(body)));
    }

    /** 部门主管节点：审批权限由 service 按预期审批人/员工校验，ADMIN 可兜底并审计。 */
    @PostMapping("/adjustments/{id}/dept-approve")
    public ApiResponse<Map<String, Object>> deptApprove(@PathVariable long id) {
        return ApiResponse.ok(service.deptApproveAdjustment(id));
    }

    @PostMapping("/adjustments/{id}/dept-reject")
    public ApiResponse<Map<String, Object>> deptReject(@PathVariable long id,
                                                       @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(service.deptRejectAdjustment(id, reason(body)));
    }

    @PostMapping("/adjustments/{id}/management-approve")
    public ApiResponse<Map<String, Object>> managementApprove(@PathVariable long id) {
        requireManagement();
        return ApiResponse.ok(service.managementApproveAdjustment(id));
    }

    @PostMapping("/adjustments/{id}/management-reject")
    public ApiResponse<Map<String, Object>> managementReject(@PathVariable long id,
                                                             @RequestBody(required = false) Map<String, Object> body) {
        requireManagement();
        return ApiResponse.ok(service.managementRejectAdjustment(id, reason(body)));
    }

    @PostMapping("/adjustments/{id}/cancel")
    public ApiResponse<Map<String, Object>> cancelAdjustment(@PathVariable long id,
                                                             @RequestBody(required = false) Map<String, Object> body) {
        requireFinanceWrite();
        return ApiResponse.ok(service.cancelAdjustment(id, reason(body)));
    }

    @GetMapping("/candidates")
    public ApiResponse<List<Map<String, Object>>> candidates(@RequestParam(required = false) String month) {
        requireRead();
        return ApiResponse.ok(service.candidates(month));
    }

    @PostMapping("/batches")
    public ApiResponse<Map<String, Object>> createBatch(@RequestParam String month,
            @RequestBody(required = false) List<PayrollReview.Line> preview) {
        requireFinanceWrite();
        return ApiResponse.ok(service.createBatch(month, preview));
    }

    @GetMapping("/batches")
    public ApiResponse<List<Map<String, Object>>> batches() {
        requireRead();
        return ApiResponse.ok(service.batches());
    }

    @GetMapping("/batches/{id}")
    public ApiResponse<Map<String, Object>> batch(@PathVariable long id) {
        requireRead();
        return ApiResponse.ok(service.batchDetail(id));
    }

    @PostMapping("/batches/{id}/submit")
    public ApiResponse<Map<String, Object>> submit(@PathVariable long id,
            @RequestBody(required = false) List<PayrollReview.Line> preview) {
        requireFinanceWrite();
        return ApiResponse.ok(service.submitBatch(id, preview));
    }

    @PostMapping("/batches/{id}/finance-approve")
    public ApiResponse<Map<String, Object>> approveBatch(@PathVariable long id) {
        requireFinanceWrite();
        return ApiResponse.ok(service.financeApproveBatch(id));
    }

    @PostMapping("/batches/{id}/finance-reject")
    public ApiResponse<Map<String, Object>> rejectBatch(@PathVariable long id,
                                                        @RequestBody(required = false) Map<String, Object> body) {
        requireFinanceWrite();
        return ApiResponse.ok(service.financeRejectBatch(id, reason(body)));
    }

    @PostMapping("/batches/{id}/cancel")
    public ApiResponse<Map<String, Object>> cancelBatch(@PathVariable long id,
                                                        @RequestBody(required = false) Map<String, Object> body) {
        requireFinanceWrite();
        return ApiResponse.ok(service.cancelBatch(id, reason(body)));
    }

    @PostMapping("/batches/{id}/dispatch")
    public ApiResponse<Map<String, Object>> dispatch(@PathVariable long id) {
        requireFinanceWrite();
        return ApiResponse.ok(service.dispatchBatch(id));
    }

    @PostMapping("/batches/{id}/mark-paid")
    public ApiResponse<Map<String, Object>> markPaid(@PathVariable long id, @RequestBody Receipt receipt) {
        requireFinanceWrite();
        return ApiResponse.ok(service.markBatchPaid(id, receipt.reference(), receipt.amount()));
    }

    @PostMapping("/batches/{id}/fail")
    public ApiResponse<Map<String, Object>> fail(@PathVariable long id,
                                                 @RequestBody(required = false) Map<String, Object> body) {
        requireFinanceWrite();
        return ApiResponse.ok(service.failBatch(id, reason(body)));
    }

    public record Receipt(String reference, java.math.BigDecimal amount) {}

    private String reason(Map<String, Object> body) {
        if (body == null) return null;
        Object r = body.get("reason");
        if (r == null) r = body.get("comment");
        return r == null ? null : String.valueOf(r);
    }

    private void requireRead() {
        FinanceRoles.require("仅财务/管理层可查看工资流程", "FINANCE", "MANAGEMENT", "ADMIN");
    }

    /** 财务节点：仅 FINANCE/ADMIN，禁止 MANAGEMENT 调用财务审批/支付操作。 */
    private void requireFinanceWrite() {
        FinanceRoles.require("仅财务/ADMIN 可执行工资财务节点操作", "FINANCE", "ADMIN");
    }

    private void requireManagement() {
        FinanceRoles.require("仅管理层/ADMIN 可审批工资管理节点", "MANAGEMENT", "ADMIN");
    }
}
