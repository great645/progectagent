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
@RequestMapping("/api/v1/enterprise/supply-chain")
@RequiredArgsConstructor
public class SupplyChainController {

    private final EnterpriseDashboardService service;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview() {
        EnterpriseAccess.requireAny("SUPPLY_CHAIN", "MANAGEMENT");
        return ApiResponse.ok(service.supplyOverview());
    }

    @GetMapping("/inventory")
    public ApiResponse<List<Map<String, Object>>> inventory() {
        EnterpriseAccess.requireAny("SUPPLY_CHAIN", "MANAGEMENT");
        return ApiResponse.ok(service.inventoryRows());
    }

    @GetMapping("/purchase-orders")
    public ApiResponse<List<Map<String, Object>>> purchaseOrders() {
        EnterpriseAccess.requireAny("SUPPLY_CHAIN", "MANAGEMENT");
        return ApiResponse.ok(service.purchaseOrderRows());
    }
}
