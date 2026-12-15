package com.jiangwei.platform.finance;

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
    public ApiResponse<Map<String, Object>> overview(@RequestParam(required = false) Integer year) {
        FinanceRoles.require("无权查看收支总表", "FINANCE", "MANAGEMENT", "ADMIN");
        return ApiResponse.ok(service.overview(service.resolveYear(year)));
    }
}
