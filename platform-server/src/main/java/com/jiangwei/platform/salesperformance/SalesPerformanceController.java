package com.jiangwei.platform.salesperformance;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/sales-perf")
@RequiredArgsConstructor
public class SalesPerformanceController {

    private final SalesPerformanceService service;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview(
            @RequestParam(defaultValue = "2026-11") String month) {
        StpUtil.checkLogin();
        return ApiResponse.ok(service.overview(month));
    }
}
