package com.jiangwei.platform.finance;

import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/finance/bonus")
@RequiredArgsConstructor
public class BonusWorkflowController {

    private final BonusWorkflowService service;
    private final DepartmentBonusService departmentBonusService;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview(
            @RequestParam(required = false) String month,
            @RequestParam(required = false) Integer year) {
        requireBusiness();
        CurrentActor.Actor actor = CurrentActor.current();
        String role = actor.role() == null ? "" : actor.role().trim().toUpperCase();
        Long scopeRepId = null;
        Long scopeRegionId = null;
        if ("SALES_REP".equals(role)) {
            scopeRepId = actor.userId();
        } else if ("SALES_MANAGER".equals(role)) {
            scopeRegionId = actor.regionId();
            if (scopeRegionId == null) {
                scopeRegionId = service.resolveRegionId(actor.userId());
            }
            if (scopeRegionId == null) {
                // 无法解析本大区时 fail-closed，返回空数据而不是全量
                scopeRegionId = -1L;
            }
        } else if (role.startsWith("SALES_") && !"SALES_DIRECTOR".equals(role)) {
            scopeRepId = actor.userId();
        }
        int resolvedYear = service.resolveYear(year);
        return ApiResponse.ok(service.overview(month, resolvedYear, scopeRepId, scopeRegionId));
    }

    @PostMapping("/monthly/generate")
    public ApiResponse<Map<String, Object>> generateMonthly(@RequestParam(required = false) String month) {
        requireFinance();
        return ApiResponse.ok(service.generateMonthly(month));
    }

    @PostMapping("/monthly/push-payroll")
    public ApiResponse<Map<String, Object>> pushMonthlyToPayroll(@RequestParam(required = false) String month) {
        requireFinance();
        return ApiResponse.ok(service.pushMonthlyToPayroll(month));
    }

    @PostMapping("/annual/generate")
    public ApiResponse<Map<String, Object>> generateAnnual(@RequestParam(required = false) Integer year) {
        requireFinance();
        return ApiResponse.ok(service.generateAnnual(year == null ? service.resolveYear(null) : year));
    }

    @PostMapping("/ratings")
    public ApiResponse<Map<String, Object>> createRating(@RequestBody Map<String, Object> body) {
        requireRatingWrite();
        return ApiResponse.ok(service.createRating(body));
    }

    @PostMapping("/ratings/{id}/dept-approve")
    public ApiResponse<Map<String, Object>> deptApproveRating(@PathVariable long id,
                                                              @RequestBody(required = false) Map<String, Object> body) {
        requireDeptManager();
        return ApiResponse.ok(service.approveRating(id, "DEPT", comment(body)));
    }

    @PostMapping("/ratings/{id}/finance-approve")
    public ApiResponse<Map<String, Object>> financeApproveRating(@PathVariable long id,
                                                                 @RequestBody(required = false) Map<String, Object> body) {
        requireFinance();
        return ApiResponse.ok(service.approveRating(id, "FINANCE", comment(body)));
    }

    @PostMapping("/ratings/{id}/reject")
    public ApiResponse<Map<String, Object>> rejectRating(@PathVariable long id,
                                                         @RequestBody(required = false) Map<String, Object> body) {
        requireDeptOrFinance();
        return ApiResponse.ok(service.rejectRating(id, reason(body)));
    }

    @PostMapping("/annual/{id}/dept-approve")
    public ApiResponse<Map<String, Object>> deptApproveAnnual(@PathVariable long id,
                                                              @RequestBody(required = false) Map<String, Object> body) {
        requireDeptManager();
        return ApiResponse.ok(service.approveAnnual(id, "DEPT", comment(body)));
    }

    @PostMapping("/annual/{id}/finance-approve")
    public ApiResponse<Map<String, Object>> financeApproveAnnual(@PathVariable long id,
                                                                 @RequestBody(required = false) Map<String, Object> body) {
        requireFinance();
        return ApiResponse.ok(service.approveAnnual(id, "FINANCE", comment(body)));
    }

    @PostMapping("/annual/{id}/management-approve")
    public ApiResponse<Map<String, Object>> managementApproveAnnual(@PathVariable long id,
                                                                    @RequestBody(required = false) Map<String, Object> body) {
        requireManagement();
        return ApiResponse.ok(service.approveAnnual(id, "MANAGEMENT", comment(body)));
    }

    @PostMapping("/annual/{id}/reject")
    public ApiResponse<Map<String, Object>> rejectAnnual(@PathVariable long id,
                                                         @RequestBody(required = false) Map<String, Object> body) {
        requireDeptOrFinance();
        return ApiResponse.ok(service.rejectAnnual(id, reason(body)));
    }

    // ------------------------------------------------------------------ 部门奖金最小闭环

    @GetMapping("/department")
    public ApiResponse<List<Map<String, Object>>> departmentBonus(@RequestParam(required = false) String month) {
        requireBusiness();
        CurrentActor.Actor actor = CurrentActor.current();
        String role = actor.role() == null ? "" : actor.role().trim().toUpperCase();
        if (role.startsWith("SALES_")) {
            // 销售受限角色不查看非销售部门奖金
            return ApiResponse.ok(List.of());
        }
        return ApiResponse.ok(departmentBonusService.list(month));
    }

    @PostMapping("/department/generate")
    public ApiResponse<Map<String, Object>> generateDepartmentBonus(@RequestParam(required = false) String month) {
        requireFinance();
        return ApiResponse.ok(departmentBonusService.generate(month));
    }

    @PostMapping("/department/{id}/submit")
    public ApiResponse<Map<String, Object>> submitDepartmentBonus(@PathVariable long id) {
        requireFinance();
        return ApiResponse.ok(departmentBonusService.submit(id));
    }

    @PostMapping("/department/{id}/approve")
    public ApiResponse<Map<String, Object>> approveDepartmentBonus(@PathVariable long id,
                                                                   @RequestBody(required = false) Map<String, Object> body) {
        requireFinance();
        return ApiResponse.ok(departmentBonusService.approve(id, comment(body)));
    }

    @PostMapping("/department/{id}/reject")
    public ApiResponse<Map<String, Object>> rejectDepartmentBonus(@PathVariable long id,
                                                                  @RequestBody(required = false) Map<String, Object> body) {
        requireFinance();
        return ApiResponse.ok(departmentBonusService.reject(id, reason(body)));
    }

    @PostMapping("/department/push-payroll")
    public ApiResponse<Map<String, Object>> pushDepartmentBonusToPayroll(
            @RequestParam(required = false) String month) {
        requireFinance();
        return ApiResponse.ok(departmentBonusService.pushToPayroll(month));
    }

    private String comment(Map<String, Object> body) {
        if (body == null) return null;
        Object c = body.get("comment");
        return c == null ? null : String.valueOf(c);
    }

    private String reason(Map<String, Object> body) {
        if (body == null) return null;
        Object c = body.get("reason");
        if (c == null) c = body.get("comment");
        return c == null ? null : String.valueOf(c);
    }

    private void requireBusiness() {
        String role = FinanceRoles.role();
        if (!"FINANCE".equals(role) && !"MANAGEMENT".equals(role) && !"ADMIN".equals(role)
                && !role.startsWith("SALES_")) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "无权查看绩效奖金");
        }
    }

    private void requireFinance() {
        FinanceRoles.require("仅财务可执行该操作", "FINANCE", "ADMIN");
    }

    private void requireDeptManager() {
        FinanceRoles.require("仅部门主管/管理层可审批", "SALES_MANAGER", "SALES_DIRECTOR", "MANAGEMENT", "ADMIN");
    }

    private void requireManagement() {
        FinanceRoles.require("仅管理层可审批", "MANAGEMENT", "ADMIN");
    }

    private void requireRatingWrite() {
        FinanceRoles.require("仅部门主管/财务/管理层可发起评级调整",
                "SALES_MANAGER", "SALES_DIRECTOR", "MANAGEMENT", "FINANCE", "ADMIN");
    }

    private void requireDeptOrFinance() {
        FinanceRoles.require("当前角色不可驳回", "SALES_MANAGER", "SALES_DIRECTOR", "MANAGEMENT", "FINANCE", "ADMIN");
    }
}
