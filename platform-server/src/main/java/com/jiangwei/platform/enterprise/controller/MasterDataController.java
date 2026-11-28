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
@RequestMapping("/api/v1/enterprise/master-data")
@RequiredArgsConstructor
public class MasterDataController {

    private final EnterpriseDashboardService service;

    @GetMapping("/summary")
    public ApiResponse<Map<String, Object>> summary() {
        EnterpriseAccess.requireLogin();
        return ApiResponse.ok(service.masterDataSummary());
    }

    @GetMapping("/customers")
    public ApiResponse<List<Map<String, Object>>> customers() {
        EnterpriseAccess.requireLogin();
        return ApiResponse.ok(service.customers());
    }

    @GetMapping("/suppliers")
    public ApiResponse<List<Map<String, Object>>> suppliers() {
        EnterpriseAccess.requireLogin();
        return ApiResponse.ok(service.suppliers());
    }

    @GetMapping("/warehouses")
    public ApiResponse<List<Map<String, Object>>> warehouses() {
        EnterpriseAccess.requireLogin();
        return ApiResponse.ok(service.warehouses());
    }

    @GetMapping("/departments")
    public ApiResponse<List<Map<String, Object>>> departments() {
        EnterpriseAccess.requireLogin();
        return ApiResponse.ok(service.departments());
    }
}
