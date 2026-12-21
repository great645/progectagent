package com.jiangwei.platform.supplychain;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/sc")
@RequiredArgsConstructor
public class SupplyChainController {

    private final SupplyChainService service;
    private final SupplyChainProcurementService procurementService;
    private final SupplyChainPlanningService planningService;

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

    @GetMapping("/procurement-options")
    public ApiResponse<Map<String, Object>> procurementOptions() {
        requireSupplyWrite();
        return ApiResponse.ok(procurementService.options());
    }

    @GetMapping("/purchase-orders")
    public ApiResponse<List<Map<String, Object>>> purchaseOrders() {
        requireSupplyRead();
        return ApiResponse.ok(service.purchaseOrders());
    }

    @GetMapping("/purchase-orders/{id}")
    public ApiResponse<Map<String, Object>> purchaseOrderDetail(@PathVariable long id) {
        requireSupplyRead();
        return ApiResponse.ok(procurementService.purchaseOrderDetail(id));
    }

    @PostMapping("/purchase-orders")
    public ApiResponse<Map<String, Object>> createPurchaseOrder(@RequestBody Map<String, Object> body) {
        requireSupplyWrite();
        return ApiResponse.ok(procurementService.createPurchaseOrder(body));
    }

    @PostMapping("/purchase-orders/{id}/approve")
    public ApiResponse<Map<String, Object>> approvePurchaseOrder(
            @PathVariable long id, @RequestBody(required = false) Map<String, Object> body) {
        requireSupplyWrite();
        return ApiResponse.ok(procurementService.approvePurchaseOrder(id, body));
    }

    @PostMapping("/purchase-orders/{id}/close")
    public ApiResponse<Map<String, Object>> closePurchaseOrder(
            @PathVariable long id, @RequestParam(required = false) String reason) {
        requireSupplyWrite();
        return ApiResponse.ok(procurementService.closePurchaseOrder(id, reason));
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

    @PostMapping("/replenishment/refresh")
    public ApiResponse<List<Map<String, Object>>> refreshReplenishment() {
        requireSupplyWrite();
        return ApiResponse.ok(planningService.refreshReplenishment());
    }

    @PostMapping("/replenishment/{id}/to-po")
    public ApiResponse<Map<String, Object>> replenishmentToPo(
            @PathVariable long id, @RequestBody(required = false) Map<String, Object> body) {
        requireSupplyWrite();
        return ApiResponse.ok(planningService.replenishmentToPurchaseOrder(id, body));
    }

    @GetMapping("/recalls")
    public ApiResponse<List<Map<String, Object>>> recalls() {
        requireSupplyRead();
        return ApiResponse.ok(service.recalls());
    }

    @GetMapping("/recalls/{id}")
    public ApiResponse<Map<String, Object>> recallDetail(@PathVariable long id) {
        requireSupplyRead();
        return ApiResponse.ok(service.recallDetail(id));
    }

    @GetMapping("/supplier-evals")
    public ApiResponse<List<Map<String, Object>>> supplierEvals(
            @RequestParam(required = false) String period) {
        requireSupplyRead();
        return ApiResponse.ok(service.supplierEvals(period));
    }

    @PostMapping("/supplier-evals/refresh")
    public ApiResponse<List<Map<String, Object>>> refreshSupplierEvals(
            @RequestParam(required = false) String period) {
        requireSupplyWrite();
        return ApiResponse.ok(procurementService.refreshSupplierEvals(period));
    }

    @GetMapping("/materials")
    public ApiResponse<List<Map<String, Object>>> materials() {
        requireSupplyRead();
        return ApiResponse.ok(service.materials());
    }

    @GetMapping("/material-batches")
    public ApiResponse<List<Map<String, Object>>> materialBatches() {
        requireSupplyRead();
        return ApiResponse.ok(service.materialBatches());
    }

    @GetMapping("/inbound-receipts")
    public ApiResponse<List<Map<String, Object>>> inboundReceipts() {
        requireSupplyRead();
        return ApiResponse.ok(service.inboundReceipts());
    }

    @GetMapping("/inbound-receipts/{id}")
    public ApiResponse<Map<String, Object>> inboundReceiptDetail(@PathVariable long id) {
        requireSupplyRead();
        return ApiResponse.ok(procurementService.inboundReceiptDetail(id));
    }

    @PostMapping("/inbound-receipts")
    public ApiResponse<Map<String, Object>> createInboundReceipt(@RequestBody Map<String, Object> body) {
        requireSupplyWrite();
        return ApiResponse.ok(procurementService.createInboundReceipt(body));
    }

    @PostMapping("/inbound-receipts/{id}/release")
    public ApiResponse<Map<String, Object>> releaseInboundReceipt(@PathVariable long id) {
        requireSupplyWrite();
        return ApiResponse.ok(procurementService.releaseInboundReceipt(id));
    }

    @PostMapping("/inbound-receipts/{id}/reject")
    public ApiResponse<Map<String, Object>> rejectInboundReceipt(
            @PathVariable long id, @RequestParam(required = false) String reason) {
        requireSupplyWrite();
        return ApiResponse.ok(procurementService.rejectInboundReceipt(id, reason));
    }

    @GetMapping("/production-orders")
    public ApiResponse<List<Map<String, Object>>> productionOrders() {
        requireSupplyRead();
        return ApiResponse.ok(service.productionOrders());
    }

    @PostMapping("/production-orders")
    public ApiResponse<Map<String, Object>> createProductionOrder(@RequestBody Map<String, Object> body) {
        requireSupplyWrite();
        return ApiResponse.ok(planningService.createProductionOrder(body));
    }

    @GetMapping("/production-reports")
    public ApiResponse<List<Map<String, Object>>> productionReports() {
        requireSupplyRead();
        return ApiResponse.ok(service.productionReports());
    }

    @GetMapping("/quality-inspections")
    public ApiResponse<List<Map<String, Object>>> qualityInspections() {
        requireSupplyRead();
        return ApiResponse.ok(service.qualityInspections());
    }

    @GetMapping("/inventory-alerts")
    public ApiResponse<List<Map<String, Object>>> inventoryAlerts() {
        requireSupplyRead();
        return ApiResponse.ok(service.inventoryAlerts());
    }

    @GetMapping("/trace/{batchNo}")
    public ApiResponse<Map<String, Object>> trace(@PathVariable String batchNo) {
        requireSupplyRead();
        return ApiResponse.ok(service.trace(batchNo));
    }

    @PostMapping("/inventory-alerts/{id}/ack")
    public ApiResponse<Map<String, Object>> acknowledgeAlert(
            @PathVariable long id,
            @RequestParam(required = false) String reason) {
        requireSupplyWrite();
        return ApiResponse.ok(service.acknowledgeAlert(id, reason));
    }

    @PostMapping("/inventory-alerts/refresh")
    public ApiResponse<List<Map<String, Object>>> refreshAlerts() {
        requireSupplyWrite();
        return ApiResponse.ok(service.refreshAlerts());
    }

    @GetMapping("/fefo/orders")
    public ApiResponse<List<Map<String, Object>>> dispatchableOrders() {
        requireSupplyWrite();
        return ApiResponse.ok(service.dispatchableOrders());
    }

    @PostMapping("/fefo/allocate/{orderId}")
    public ApiResponse<Map<String, Object>> allocate(@PathVariable long orderId) {
        requireSupplyWrite();
        return ApiResponse.ok(service.allocateFefo(orderId));
    }

    @PostMapping("/fefo/deliveries/{id}/cancel")
    public ApiResponse<Map<String, Object>> cancelDelivery(@PathVariable long id) {
        requireSupplyWrite();
        return ApiResponse.ok(service.cancelDelivery(id));
    }

    @PostMapping("/production-reports")
    public ApiResponse<Map<String, Object>> createProductionReport(@RequestBody Map<String, Object> body) {
        requireSupplyWrite();
        return ApiResponse.ok(service.createProductionReport(body));
    }

    @PostMapping("/production-reports/bom")
    public ApiResponse<Map<String, Object>> reportWithBom(@RequestBody Map<String, Object> body) {
        requireSupplyWrite();
        return ApiResponse.ok(planningService.reportWithBom(body));
    }

    @PostMapping("/quality-inspections")
    public ApiResponse<Map<String, Object>> createQualityInspection(@RequestBody Map<String, Object> body) {
        requireSupplyWrite();
        return ApiResponse.ok(service.createQualityInspection(body));
    }

    @PostMapping("/recalls")
    public ApiResponse<Map<String, Object>> createRecall(@RequestBody Map<String, Object> body) {
        requireSupplyWrite();
        return ApiResponse.ok(service.createRecall(body));
    }

    @PostMapping("/recalls/{id}/notify")
    public ApiResponse<Map<String, Object>> notifyRecall(@PathVariable long id) {
        requireSupplyWrite();
        return ApiResponse.ok(service.notifyRecall(id));
    }

    @PostMapping("/recalls/{id}/start")
    public ApiResponse<Map<String, Object>> startRecall(@PathVariable long id) {
        requireSupplyWrite();
        return ApiResponse.ok(service.startRecall(id));
    }

    @PostMapping("/recalls/{id}/close")
    public ApiResponse<Map<String, Object>> closeRecall(
            @PathVariable long id,
            @RequestParam(required = false) String note,
            @RequestParam(required = false) BigDecimal recoveredQty) {
        requireSupplyWrite();
        return ApiResponse.ok(service.closeRecall(id, note, recoveredQty));
    }

    // ==================== 退货闭环 ====================

    @GetMapping("/returns")
    public ApiResponse<List<Map<String, Object>>> returns() {
        requireSupplyRead();
        return ApiResponse.ok(planningService.returns());
    }

    @GetMapping("/returns/{id}")
    public ApiResponse<Map<String, Object>> returnDetail(@PathVariable long id) {
        requireSupplyRead();
        return ApiResponse.ok(planningService.returnDetail(id));
    }

    @PostMapping("/returns")
    public ApiResponse<Map<String, Object>> createReturn(@RequestBody Map<String, Object> body) {
        requireSupplyWrite();
        return ApiResponse.ok(planningService.createReturn(body));
    }

    @PostMapping("/returns/{id}/quarantine")
    public ApiResponse<Map<String, Object>> quarantineReturn(@PathVariable long id) {
        requireSupplyWrite();
        return ApiResponse.ok(planningService.quarantineReturn(id));
    }

    @PostMapping("/returns/{id}/inspect")
    public ApiResponse<Map<String, Object>> inspectReturn(
            @PathVariable long id, @RequestBody(required = false) Map<String, Object> body) {
        requireSupplyWrite();
        return ApiResponse.ok(planningService.inspectReturn(id, body));
    }

    @PostMapping("/returns/{id}/dispose")
    public ApiResponse<Map<String, Object>> disposeReturn(
            @PathVariable long id, @RequestBody(required = false) Map<String, Object> body) {
        requireSupplyWrite();
        return ApiResponse.ok(planningService.disposeReturn(id, body));
    }

    @PostMapping("/returns/{id}/finance")
    public ApiResponse<Map<String, Object>> processReturnFinance(
            @PathVariable long id, @RequestBody(required = false) Map<String, Object> body) {
        if (!"FINANCE".equals(currentRole()) && !"ADMIN".equals(currentRole())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "请交由财务在退货红冲中复核");
        }
        return ApiResponse.ok(planningService.processReturnFinance(id, body));
    }

    private String currentRole() {
        return String.valueOf(StpUtil.getSession().get("role"));
    }

    private void requireSupplyRead() {
        String role = currentRole();
        if (!"SUPPLY_CHAIN".equals(role) && !"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权查看供应链数据");
        }
    }

    /**
     * 写操作仅 SUPPLY_CHAIN / ADMIN；MANAGEMENT 默认只读（D5）。
     */
    private void requireSupplyWrite() {
        String role = currentRole();
        if (!"SUPPLY_CHAIN".equals(role) && !"ADMIN".equals(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "仅供应链/管理员可执行该写操作（管理层只读）");
        }
    }
}
