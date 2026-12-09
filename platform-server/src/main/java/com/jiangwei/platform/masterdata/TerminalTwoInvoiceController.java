package com.jiangwei.platform.masterdata;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/terminal-warning/two-invoice")
@RequiredArgsConstructor
public class TerminalTwoInvoiceController {

    private final TerminalTwoInvoiceService service;

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list() {
        StpUtil.checkLogin();
        return ApiResponse.ok(service.list());
    }

    @GetMapping("/{id}")
    public ApiResponse<Map<String, Object>> detail(@PathVariable long id) {
        StpUtil.checkLogin();
        return ApiResponse.ok(service.evaluateById(id));
    }

    @PostMapping("/{id}/review")
    public ApiResponse<Map<String, Object>> review(@PathVariable long id,
                                                   @RequestBody Map<String, String> body) {
        StpUtil.checkLogin();
        return ApiResponse.ok(service.review(id,
                body.getOrDefault("status", "UNREVIEWED"),
                body.getOrDefault("note", ""),
                body.get("assigneeRole")));
    }
}
