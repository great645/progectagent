package com.jiangwei.platform.sales.tob;

import com.jiangwei.platform.finance.CurrentActor;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * ToB 销售最小闭环接口：客户/信用/销售订单/状态机/退货。
 * 权限与数据范围在 SalesTobService 内按角色统一校验。
 */
@RestController
@RequestMapping("/api/v1/sales")
@RequiredArgsConstructor
public class SalesTobController {

    private final SalesTobService service;

    @GetMapping("/order-products")
    public ApiResponse<java.util.List<Map<String, Object>>> orderProducts(@RequestParam(defaultValue = "") String keyword) {
        return ApiResponse.ok(service.orderProducts(CurrentActor.current(), keyword));
    }

    @GetMapping("/customers/{id}/handoff")
    public ApiResponse<Map<String, Object>> handoff(@PathVariable long id) {
        return ApiResponse.ok(service.handoffState(CurrentActor.current(), id));
    }

    @PostMapping("/customers/{id}/handoff")
    public ApiResponse<Map<String, Object>> handoff(@PathVariable long id, @RequestBody Map<String, Object> body) {
        return ApiResponse.ok(service.handoff(CurrentActor.current(), id, body));
    }

    @GetMapping("/representatives")
    public ApiResponse<java.util.List<Map<String, Object>>> representatives(@RequestParam(required = false) Long customerId) {
        return ApiResponse.ok(service.representatives(CurrentActor.current(), customerId));
    }

    @GetMapping("/customers")
    public ApiResponse<Map<String, Object>> customers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(service.listCustomers(CurrentActor.current(), page, size, keyword));
    }

    @PostMapping("/customers")
    public ApiResponse<Map<String, Object>> createCustomer(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok(service.createCustomer(CurrentActor.current(), body));
    }

    @PutMapping("/customers/{id}")
    public ApiResponse<Map<String, Object>> updateCustomer(@PathVariable long id,
                                                           @RequestBody Map<String, Object> body) {
        return ApiResponse.ok(service.updateCustomer(CurrentActor.current(), id, body));
    }

    @GetMapping("/customers/{id}/credit")
    public ApiResponse<Map<String, Object>> credit(@PathVariable long id) {
        return ApiResponse.ok(service.creditCheck(CurrentActor.current(), id));
    }

    @PostMapping("/customers/{id}/credit-hold")
    public ApiResponse<Map<String, Object>> creditHold(@PathVariable long id,
                                                       @RequestBody(required = false) Map<String, Object> body) {
        boolean hold = body != null && Boolean.parseBoolean(String.valueOf(body.getOrDefault("hold", body.get("creditHold"))));
        String reason = body == null ? null : (body.get("reason") == null ? null : String.valueOf(body.get("reason")));
        return ApiResponse.ok(service.setCreditHold(CurrentActor.current(), id, hold, reason));
    }

    @GetMapping("/orders")
    public ApiResponse<Map<String, Object>> orders(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Long customerId) {
        return ApiResponse.ok(service.listOrders(CurrentActor.current(), page, size, status, customerId));
    }

    @GetMapping("/orders/{id}")
    public ApiResponse<Map<String, Object>> order(@PathVariable long id) {
        return ApiResponse.ok(service.getOrder(CurrentActor.current(), id));
    }

    @PostMapping("/orders")
    public ApiResponse<Map<String, Object>> createOrder(
            @RequestBody Map<String, Object> body,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestHeader(value = "X-Idempotency-Key", required = false) String altIdempotencyKey) {
        String key = idempotencyKey != null && !idempotencyKey.isBlank() ? idempotencyKey : altIdempotencyKey;
        return ApiResponse.ok(service.createOrder(CurrentActor.current(), body, key));
    }

    @PostMapping("/orders/{id}/transition")
    public ApiResponse<Map<String, Object>> transition(@PathVariable long id,
                                                       @RequestBody Map<String, Object> body) {
        String target = body == null ? null : (body.get("status") == null ? null : String.valueOf(body.get("status")));
        String note = body == null ? null : (body.get("note") != null ? String.valueOf(body.get("note"))
                : (body.get("reason") != null ? String.valueOf(body.get("reason")) : null));
        return ApiResponse.ok(service.transitionOrder(CurrentActor.current(), id, target, note));
    }

    @PostMapping("/orders/{id}/returns")
    public ApiResponse<Map<String, Object>> returns(@PathVariable long id,
                                                    @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(service.returnOrder(CurrentActor.current(), id, body));
    }

    @GetMapping("/returns")
    public ApiResponse<Map<String, Object>> listReturns(@RequestParam(required = false) Long orderId) {
        return ApiResponse.ok(service.listReturns(CurrentActor.current(), orderId));
    }
}
