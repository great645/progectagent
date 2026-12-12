package com.jiangwei.platform.finance;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/finance/income-statement")
@RequiredArgsConstructor
public class IncomeStatementController {

    private final IncomeStatementService service;

    @GetMapping
    public ApiResponse<Map<String, Object>> overview(@RequestParam(defaultValue = "2026") int year) {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"FINANCE".equals(role) && !"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "无权查看收支总表");
        }
        return ApiResponse.ok(service.overview(year));
    }
}
