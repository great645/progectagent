package com.jiangwei.platform.finance;

import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 财务跨模块联动接口：供应链 AP（GRN→应付、三单匹配、付款核销）、
 * 出库-发票回写（FIN_BATCH_COVERAGE）、退货财务红冲/奖金追回。
 * 写操作仅 FINANCE/ADMIN；读操作 FINANCE/MANAGEMENT/ADMIN。
 */
@RestController
@RequestMapping("/api/v1/finance")
@RequiredArgsConstructor
public class FinanceReconciliationController {

    private final FinanceApService apService;
    private final FinanceBatchLinkService batchLinkService;
    private final FinanceReturnService returnService;

    // ------------------------------------------------------------------ AP / 采购发票 / 付款核销

    @GetMapping("/ap/payables")
    public ApiResponse<List<Map<String, Object>>> payables(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String matchStatus) {
        requireRead();
        return ApiResponse.ok(apService.listPayables(status, matchStatus));
    }

    @GetMapping("/ap/payables/{id}")
    public ApiResponse<Map<String, Object>> payable(@PathVariable long id) {
        requireRead();
        return ApiResponse.ok(apService.payableDetail(id));
    }

    @PostMapping("/ap/sync-from-grn")
    public ApiResponse<Map<String, Object>> syncAp(@RequestParam(required = false) Long grnId) {
        requireWrite();
        return ApiResponse.ok(apService.syncFromReleasedGrns(grnId));
    }

    @PostMapping("/ap/payables/{id}/match")
    public ApiResponse<Map<String, Object>> match(@PathVariable long id,
                                                  @RequestBody Map<String, Object> body) {
        requireWrite();
        return ApiResponse.ok(apService.matchPayable(id, body));
    }

    @PostMapping("/ap/payables/{id}/match/override")
    public ApiResponse<Map<String, Object>> overrideMatch(@PathVariable long id,
                                                          @RequestBody(required = false) Map<String, Object> body) {
        requireWrite();
        String reason = body == null || body.get("reason") == null ? null : String.valueOf(body.get("reason"));
        return ApiResponse.ok(apService.overrideMatch(id, reason));
    }

    @PostMapping("/ap/payables/{id}/settle")
    public ApiResponse<Map<String, Object>> settle(@PathVariable long id,
                                                   @RequestBody Map<String, Object> body) {
        requireWrite();
        return ApiResponse.ok(apService.settlePayable(id, body));
    }

    // ------------------------------------------------------------------ 出库-发票回写 / 批次成本覆盖

    @GetMapping("/batch-links/options")
    public ApiResponse<List<Map<String, Object>>> batchOptions(
            @RequestParam String kind, @RequestParam(defaultValue = "") String keyword) {
        requireWrite();
        return ApiResponse.ok(batchLinkService.options(kind, keyword));
    }

    @GetMapping("/batch-links/coverage")
    public ApiResponse<Map<String, Object>> coverage() {
        requireRead();
        return ApiResponse.ok(batchLinkService.coverage());
    }

    @PostMapping("/batch-links/sync")
    public ApiResponse<Map<String, Object>> syncBatchLinks() {
        requireWrite();
        return ApiResponse.ok(batchLinkService.sync());
    }

    @PostMapping("/batch-links/{deliveryId}/invoice/{invoiceId}")
    public ApiResponse<Map<String, Object>> link(@PathVariable long deliveryId,
                                                 @PathVariable long invoiceId) {
        requireWrite();
        return ApiResponse.ok(batchLinkService.link(deliveryId, invoiceId));
    }

    // ------------------------------------------------------------------ 退货财务红冲 / 奖金追回

    @PostMapping("/returns/{id}/reversal")
    public ApiResponse<Map<String, Object>> reverseReturn(@PathVariable long id,
                                                          @RequestBody(required = false) Map<String, Object> body) {
        requireWrite();
        return ApiResponse.ok(returnService.reverseReturn(id, body));
    }

    @GetMapping("/returns/credits")
    public ApiResponse<List<Map<String, Object>>> creditNotes() {
        requireRead();
        return ApiResponse.ok(returnService.creditNotes());
    }

    private void requireWrite() {
        FinanceRoles.require("仅财务/ADMIN 可执行该财务联动写操作", "FINANCE", "ADMIN");
    }

    private void requireRead() {
        FinanceRoles.require("无权查看财务联动数据", "FINANCE", "MANAGEMENT", "ADMIN");
    }
}
