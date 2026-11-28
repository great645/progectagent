package com.jiangwei.platform.enterprise.controller;

import com.jiangwei.platform.enterprise.EnterpriseAccess;
import com.jiangwei.platform.enterprise.EnterpriseDashboardService;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/enterprise/finance")
@RequiredArgsConstructor
public class FinanceController {

    private final EnterpriseDashboardService service;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview() {
        EnterpriseAccess.requireAny("FINANCE", "MANAGEMENT");
        return ApiResponse.ok(service.financeOverview());
    }

    @GetMapping("/invoices")
    public ApiResponse<List<Map<String, Object>>> invoices() {
        EnterpriseAccess.requireAny("FINANCE", "MANAGEMENT");
        return ApiResponse.ok(service.invoiceRows());
    }

    @GetMapping("/expenses")
    public ApiResponse<List<Map<String, Object>>> expenses() {
        EnterpriseAccess.requireAny("FINANCE", "MANAGEMENT");
        return ApiResponse.ok(service.expenseRows());
    }
}
