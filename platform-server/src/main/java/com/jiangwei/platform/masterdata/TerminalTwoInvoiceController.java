package com.jiangwei.platform.masterdata;

import com.jiangwei.platform.finance.CurrentActor;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/**
 * 两票制核验与复核接口。
 *
 * <p>读权限：管理员/管理层/财务/供应链/销售序列；复核与工单处置：管理员/管理层/财务/销售总监/供应链。
 * 未登录或角色不在白名单统一 403，不放开所有登录用户。</p>
 */
@RestController
@RequestMapping("/api/v1/terminal-warning/two-invoice")
@RequiredArgsConstructor
public class TerminalTwoInvoiceController {

    private final TerminalTwoInvoiceService service;

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list() {
        requireRead();
        return ApiResponse.ok(service.list());
    }

    @GetMapping("/{id}")
    public ApiResponse<Map<String, Object>> detail(@PathVariable long id) {
        requireRead();
        return ApiResponse.ok(service.evaluateById(id));
    }

    /**
     * 人工复核。兼容前端现有字段：status / review_status、note / review_note、
     * assigneeRole / assignee_role、assigneeName / assignee_name。
     */
    @PostMapping("/{id}/review")
    public ApiResponse<Map<String, Object>> review(@PathVariable long id,
                                                   @RequestBody Map<String, String> body) {
        CurrentActor.Actor actor = requireReview();
        String status = firstNonBlank(body.get("status"), body.get("review_status"));
        String note = firstNonBlank(body.get("note"), body.get("review_note"));
        String assigneeRole = firstNonBlank(body.get("assigneeRole"), body.get("assignee_role"));
        String assigneeName = firstNonBlank(body.get("assigneeName"), body.get("assignee_name"));
        return ApiResponse.ok(service.review(id, status, note, assigneeRole, assigneeName, actor));
    }

    /** 管理员重开已复核记录（回到 UNREVIEWED）。 */
    @PostMapping("/{id}/reopen")
    public ApiResponse<Map<String, Object>> reopen(@PathVariable long id,
                                                   @RequestBody(required = false) Map<String, String> body) {
        CurrentActor.Actor actor = requireAdmin();
        String note = body == null ? null : firstNonBlank(body.get("note"), body.get("review_note"));
        return ApiResponse.ok(service.reopen(id, note, actor));
    }

    /** 查询处置工单（可按预警记录过滤）。 */
    @GetMapping("/{id}/history")
    public ApiResponse<List<Map<String,Object>>> history(@PathVariable long id) {
        requireReview();
        return ApiResponse.ok(service.history(id));
    }

    @GetMapping("/tickets")
    public ApiResponse<List<Map<String, Object>>> tickets(@RequestParam(required = false) Long warningId) {
        requireRead();
        return ApiResponse.ok(service.tickets(warningId));
    }

    /** 关闭处置工单（OPEN -> CLOSED）。 */
    @PostMapping("/tickets/{id}/close")
    public ApiResponse<Map<String, Object>> closeTicket(@PathVariable long id,
                                                        @RequestBody(required = false) Map<String, String> body) {
        CurrentActor.Actor actor = requireReview();
        String note = body == null ? null : firstNonBlank(body.get("note"), body.get("closeReason"), body.get("reason"));
        return ApiResponse.ok(service.closeTicket(id, note, actor));
    }

    /** 转派处置工单（仅 OPEN 工单，必须指定真实被指派人）。 */
    @PostMapping("/tickets/{id}/transfer")
    public ApiResponse<Map<String, Object>> transferTicket(@PathVariable long id,
                                                           @RequestBody Map<String, String> body) {
        CurrentActor.Actor actor = requireReview();
        String role = firstNonBlank(body.get("assigneeRole"), body.get("assignee_role"));
        String name = firstNonBlank(body.get("assigneeName"), body.get("assignee_name"));
        String note = firstNonBlank(body.get("note"), body.get("reason"));
        return ApiResponse.ok(service.transferTicket(id, role, name, note, actor));
    }

    private CurrentActor.Actor requireRead() {
        CurrentActor.Actor actor = CurrentActor.current();
        if (!TerminalTwoInvoiceService.canReadRole(actor.role())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权查看两票制核验数据");
        }
        return actor;
    }

    private CurrentActor.Actor requireReview() {
        CurrentActor.Actor actor = CurrentActor.current();
        if (!TerminalTwoInvoiceService.canReviewRole(actor.role())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "仅管理员/管理层/财务/销售总监/供应链可复核或处置两票制预警");
        }
        return actor;
    }

    private CurrentActor.Actor requireAdmin() {
        CurrentActor.Actor actor = CurrentActor.current();
        if (actor == null || !actor.hasRole("ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅管理员可重开两票制复核");
        }
        return actor;
    }

    private String firstNonBlank(String... values) {
        if (values != null) {
            for (String v : values) {
                if (v != null && !v.isBlank()) return v;
            }
        }
        return null;
    }
}
