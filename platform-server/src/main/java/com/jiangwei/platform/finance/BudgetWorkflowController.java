package com.jiangwei.platform.finance;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/finance/budget")
@RequiredArgsConstructor
public class BudgetWorkflowController {

    private final BudgetWorkflowService service;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview(@RequestParam(defaultValue = "2027") int year) {
        requireFinanceRead();
        return ApiResponse.ok(service.overview(year));
    }

    @PostMapping("/proposals")
    public ApiResponse<Map<String, Object>> propose(@RequestParam(defaultValue = "2027") int year) {
        requireFinance();
        return ApiResponse.ok(service.propose(year));
    }

    @GetMapping("/proposals/{id}")
    public ApiResponse<Map<String, Object>> detail(@PathVariable long id) {
        requireFinanceRead();
        return ApiResponse.ok(service.detail(id));
    }

    @PutMapping("/proposals/{id}/amount")
    public ApiResponse<Map<String, Object>> adjust(@PathVariable long id, @RequestBody Map<String, Object> body) {
        requireFinance();
        return ApiResponse.ok(service.adjustAmount(id, new BigDecimal(String.valueOf(body.get("amount")))));
    }

    @PostMapping("/proposals/{id}/approve")
    public ApiResponse<Map<String, Object>> approve(@PathVariable long id,
                                                    @RequestParam String stage) {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if ("FINANCE".equalsIgnoreCase(stage)) {
            requireFinance();
        } else if ("MANAGEMENT".equalsIgnoreCase(stage)) {
            if (!"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
                throw forbidden("仅管理层可审批");
            }
        } else if (!"ADMIN".equals(role)) {
            throw forbidden("股东会+CEO节点仅管理员/授权角色可确认");
        }
        return ApiResponse.ok(service.approve(id, stage));
    }

    private void requireFinanceRead() {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"FINANCE".equals(role) && !"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
            throw forbidden("无权查看预算");
        }
    }

    private void requireFinance() {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"FINANCE".equals(role) && !"ADMIN".equals(role)) {
            throw forbidden("仅财务可提出/调整预算");
        }
    }

    private RuntimeException forbidden(String msg) {
        return new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.FORBIDDEN, msg);
    }
}
