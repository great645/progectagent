package com.jiangwei.platform.supplychain;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/sc")
@RequiredArgsConstructor
public class SupplyChainController {

    private final SupplyChainService service;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview() {
        requireSupplyRead();
        return ApiResponse.ok(service.overview());
    }

    @GetMapping("/inventory")
    public ApiResponse<List<Map<String, Object>>> inventory(
            @RequestParam(defaultValue = "false") boolean expiringOnly) {
        requireSupplyRead();
        return ApiResponse.ok(service.inventory(expiringOnly));
    }

    @GetMapping("/purchase-orders")
    public ApiResponse<List<Map<String, Object>>> purchaseOrders() {
        requireSupplyRead();
        return ApiResponse.ok(service.purchaseOrders());
    }

    @GetMapping("/qualifications")
    public ApiResponse<List<Map<String, Object>>> qualifications() {
        requireSupplyRead();
        return ApiResponse.ok(service.qualifications());
    }

    @GetMapping("/replenishment")
    public ApiResponse<List<Map<String, Object>>> replenishment() {
        requireSupplyRead();
        return ApiResponse.ok(service.replenishment());
    }

    @GetMapping("/recalls")
    public ApiResponse<List<Map<String, Object>>> recalls() {
        requireSupplyRead();
        return ApiResponse.ok(service.recalls());
    }

    @GetMapping("/supplier-evals")
    public ApiResponse<List<Map<String, Object>>> supplierEvals() {
        requireSupplyRead();
        return ApiResponse.ok(service.supplierEvals());
    }

    @PostMapping("/fefo/allocate/{orderId}")
    public ApiResponse<Map<String, Object>> allocate(@PathVariable long orderId) {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"SUPPLY_CHAIN".equals(role) && !"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "仅供应链/管理层可执行 FEFO 出库");
        }
        return ApiResponse.ok(service.allocateFefo(orderId));
    }

    private void requireSupplyRead() {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"SUPPLY_CHAIN".equals(role) && !"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "无权查看供应链数据");
        }
    }
}
