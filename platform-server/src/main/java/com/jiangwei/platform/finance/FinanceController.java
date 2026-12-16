package com.jiangwei.platform.finance;

import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/finance")
@RequiredArgsConstructor
public class FinanceController {

    private final FinanceService service;
    private final FinExpenseService expenseService;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview(@RequestParam(required = false) String month) {
        requireFinanceRead();
        return ApiResponse.ok(service.overview(month));
    }

    /**
     * 财务视角 ToB 销售绩效只读汇总（销售额/回款/毛利/退货/目标达成/评级/奖金）。
     * 仅 FINANCE/MANAGEMENT/ADMIN 可见；销售角色按现有范围继续使用 /api/v1/sales-perf/overview。
     */
    @GetMapping("/tob-performance")
    public ApiResponse<Map<String, Object>> tobPerformance(@RequestParam(required = false) String month) {
        requireFinanceRead();
        return ApiResponse.ok(service.tobPerformance(month));
    }

    /** 旧版单步审批已下线（D2）：保留映射并返回 410 明确错误，不再写 payment_plan。 */
    @PostMapping("/payroll-adjustments/{id}/approve")
    public ApiResponse<Map<String, Object>> approvePayroll(@PathVariable long id) {
        // 保留路径映射（不因删映射导致旧前端 500），对旧的财务/管理层调用统一返回 410 明确错误
        requireFinanceRead();
        throw new ResponseStatusException(HttpStatus.GONE,
                "旧版工资调整单步审批 /api/v1/finance/payroll-adjustments/{id}/approve 已下线，"
                        + "请使用 /api/v1/finance/payroll/adjustments/{id}/finance-approve 与 management-approve");
    }

    @GetMapping("/expenses")
    public ApiResponse<List<Map<String, Object>>> expenses(@RequestParam(required = false) String month) {
        requireFinanceRead();
        String resolved = (month == null || month.isBlank()) ? service.resolveMonth(null) : month;
        return ApiResponse.ok(expenseService.listExpenses(resolved));
    }

    @PostMapping("/expenses")
    public ApiResponse<Map<String, Object>> createExpense(@RequestBody Map<String, Object> body) {
        requireFinance();
        return ApiResponse.ok(expenseService.createExpense(body));
    }

    @PostMapping("/expenses/{id}/approve")
    public ApiResponse<Map<String, Object>> approveExpense(@PathVariable long id,
                                                           @RequestBody(required = false) Map<String, Object> body) {
        requireFinance();
        String comment = body == null || body.get("comment") == null ? null : String.valueOf(body.get("comment"));
        return ApiResponse.ok(expenseService.approveExpense(id, comment));
    }

    @PostMapping("/expenses/{id}/reject")
    public ApiResponse<Map<String, Object>> rejectExpense(@PathVariable long id,
                                                          @RequestBody(required = false) Map<String, Object> body) {
        requireFinance();
        String reason = body == null || body.get("reason") == null ? null : String.valueOf(body.get("reason"));
        return ApiResponse.ok(expenseService.rejectExpense(id, reason));
    }

    private void requireFinance() {
        FinanceRoles.require("仅财务/ADMIN 可操作", "FINANCE", "ADMIN");
    }

    private void requireFinanceRead() {
        FinanceRoles.require("无权查看财务数据", "FINANCE", "MANAGEMENT", "ADMIN");
    }
}
