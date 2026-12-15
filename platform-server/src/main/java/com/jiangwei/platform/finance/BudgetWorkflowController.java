package com.jiangwei.platform.finance;

import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/finance/budget")
@RequiredArgsConstructor
public class BudgetWorkflowController {

    private final BudgetWorkflowService service;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview(@RequestParam(required = false) Integer year) {
        requireFinanceRead();
        return ApiResponse.ok(service.overview(resolveYear(year)));
    }

    @PostMapping("/proposals")
    public ApiResponse<Map<String, Object>> propose(@RequestParam(required = false) Integer year) {
        requireFinance();
        return ApiResponse.ok(service.propose(resolveYear(year)));
    }

    @GetMapping("/proposals/{id}")
    public ApiResponse<Map<String, Object>> detail(@PathVariable long id) {
        requireFinanceRead();
        return ApiResponse.ok(service.detail(id));
    }

    @PutMapping("/proposals/{id}/amount")
    public ApiResponse<Map<String, Object>> adjust(@PathVariable long id, @RequestBody Map<String, Object> body) {
        requireFinance();
        if (body == null || body.get("amount") == null) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "amount 不能为空");
        }
        BigDecimal amount;
        try {
            amount = new BigDecimal(String.valueOf(body.get("amount")).trim());
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "amount 格式不正确");
        }
        return ApiResponse.ok(service.adjustAmount(id, amount));
    }

    @PostMapping("/proposals/{id}/approve")
    public ApiResponse<Map<String, Object>> approve(@PathVariable long id,
                                                    @RequestParam String stage,
                                                    @RequestBody(required = false) Map<String, Object> body) {
        String s = stage == null ? "" : stage.trim().toUpperCase(java.util.Locale.ROOT);
        if ("FINANCE".equals(s)) {
            FinanceRoles.require("仅财务可审批财务节点", "FINANCE", "ADMIN");
        } else if ("MANAGEMENT".equals(s)) {
            FinanceRoles.require("仅管理层可审批管理节点", "MANAGEMENT", "ADMIN");
        } else if ("SHAREHOLDER_CEO".equals(s) || "FINAL".equals(s)
                || "SHAREHOLDER+CEO".equals(s) || "SHAREHOLDER_AND_CEO".equals(s)) {
            // 治理终审：当前无独立治理角色，仅 ADMIN 兜底确认并在审计中留痕
            FinanceRoles.require("股东会+CEO终审仅治理角色/ADMIN 可确认", "ADMIN");
        } else {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "stage 仅支持 FINANCE/MANAGEMENT/SHAREHOLDER_CEO");
        }
        String comment = body == null || body.get("comment") == null ? null : String.valueOf(body.get("comment"));
        return ApiResponse.ok(service.approve(id, stage, comment));
    }

    @PostMapping("/proposals/{id}/reject")
    public ApiResponse<Map<String, Object>> reject(@PathVariable long id,
                                                   @RequestBody(required = false) Map<String, Object> body) {
        FinanceRoles.require("仅财务/管理层/ADMIN 可驳回预算提案", "FINANCE", "MANAGEMENT", "ADMIN");
        String reason = body == null || body.get("reason") == null ? null : String.valueOf(body.get("reason"));
        return ApiResponse.ok(service.reject(id, reason));
    }

    private int resolveYear(Integer year) {
        return year == null ? PeriodSupport.currentYear() + 1 : PeriodSupport.requireYear(year);
    }

    private void requireFinanceRead() {
        FinanceRoles.require("无权查看预算", "FINANCE", "MANAGEMENT", "ADMIN");
    }

    private void requireFinance() {
        FinanceRoles.require("仅财务可提出/调整预算", "FINANCE", "ADMIN");
    }
}
