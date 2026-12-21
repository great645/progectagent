package com.jiangwei.platform.masterdata;

import com.jiangwei.platform.finance.CurrentActor;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 主数据统一维护接口（D9）：分页查询、幂等 upsert、批量导入与终端/SKU 映射。
 * 角色在 Service 内统一校验；不放开匿名或普通 MEMBER 访问。
 */
@RestController
@RequestMapping("/api/v1/master-data")
@RequiredArgsConstructor
public class MasterDataController {

    private final MasterDataService service;

    @GetMapping("/customers")
    public ApiResponse<Map<String, Object>> customers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(service.listCustomers(CurrentActor.current(), page, size, keyword, status));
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

    @PostMapping("/customers/import")
    public ApiResponse<Map<String, Object>> importCustomers(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok(service.importCustomers(CurrentActor.current(), body));
    }

    @GetMapping("/suppliers")
    public ApiResponse<Map<String, Object>> suppliers(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(service.listSuppliers(CurrentActor.current(), page, size, keyword, status));
    }

    @PostMapping("/suppliers")
    public ApiResponse<Map<String, Object>> createSupplier(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok(service.createSupplier(CurrentActor.current(), body));
    }

    @PutMapping("/suppliers/{id}")
    public ApiResponse<Map<String, Object>> updateSupplier(@PathVariable long id,
                                                           @RequestBody Map<String, Object> body) {
        return ApiResponse.ok(service.updateSupplier(CurrentActor.current(), id, body));
    }

    @PostMapping("/suppliers/import")
    public ApiResponse<Map<String, Object>> importSuppliers(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok(service.importSuppliers(CurrentActor.current(), body));
    }

    @GetMapping("/products")
    public ApiResponse<Map<String, Object>> products(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String status) {
        return ApiResponse.ok(service.listProducts(CurrentActor.current(), page, size, keyword, status));
    }

    @PostMapping("/products")
    public ApiResponse<Map<String, Object>> createProduct(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok(service.createProduct(CurrentActor.current(), body));
    }

    @PutMapping("/products/{id}")
    public ApiResponse<Map<String, Object>> updateProduct(@PathVariable long id,
                                                          @RequestBody Map<String, Object> body) {
        return ApiResponse.ok(service.updateProduct(CurrentActor.current(), id, body));
    }

    @PostMapping("/products/import")
    public ApiResponse<Map<String, Object>> importProducts(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok(service.importProducts(CurrentActor.current(), body));
    }

    @GetMapping("/terminal-aliases")
    public ApiResponse<Map<String, Object>> terminalAliases(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(service.listTerminalAliases(CurrentActor.current(), page, size, keyword));
    }

    @PostMapping("/terminal-aliases")
    public ApiResponse<Map<String, Object>> upsertTerminalAlias(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok(service.upsertTerminalAlias(CurrentActor.current(), body));
    }

    @PostMapping("/terminal-aliases/import")
    public ApiResponse<Map<String, Object>> importTerminalAliases(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok(service.importTerminalAliases(CurrentActor.current(), body));
    }

    @GetMapping("/terminal-aliases/resolve")
    public ApiResponse<Map<String, Object>> resolveTerminal(@RequestParam String terminal) {
        return ApiResponse.ok(service.resolveTerminal(CurrentActor.current(), terminal));
    }

    @GetMapping("/product-aliases")
    public ApiResponse<Map<String, Object>> productAliases(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String keyword) {
        return ApiResponse.ok(service.listProductAliases(CurrentActor.current(), page, size, keyword));
    }

    @PostMapping("/product-aliases")
    public ApiResponse<Map<String, Object>> upsertProductAlias(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok(service.upsertProductAlias(CurrentActor.current(), body));
    }

    @PostMapping("/product-aliases/import")
    public ApiResponse<Map<String, Object>> importProductAliases(@RequestBody Map<String, Object> body) {
        return ApiResponse.ok(service.importProductAliases(CurrentActor.current(), body));
    }
}
