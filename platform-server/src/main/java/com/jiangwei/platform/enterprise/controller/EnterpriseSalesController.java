package com.jiangwei.platform.enterprise.controller;

import com.jiangwei.platform.enterprise.EnterpriseAccess;
import com.jiangwei.platform.enterprise.EnterpriseDashboardService;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/enterprise/sales")
@RequiredArgsConstructor
public class EnterpriseSalesController {

    private final EnterpriseDashboardService service;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview(
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate) {
        EnterpriseAccess.requireAny("SALES_REP", "SALES_MANAGER", "SALES_DIRECTOR", "MANAGEMENT");
        LocalDate start = startDate == null || startDate.isBlank()
                ? LocalDate.of(2026, 1, 1) : LocalDate.parse(startDate);
        LocalDate end = endDate == null || endDate.isBlank()
                ? LocalDate.of(2026, 5, 31) : LocalDate.parse(endDate);
        return ApiResponse.ok(service.salesOverview(start, end));
    }
}
