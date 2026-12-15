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
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!role.startsWith("SALES_") && !"MANAGEMENT".equals(role) && !"ADMIN".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "无权查看销售绩效");
        }
        Long repId = null;
        Long regionId = null;
        if (role.startsWith("SALES_")) {
            repId = StpUtil.getLoginIdAsLong();
            Object region = StpUtil.getSession().get("regionId");
            if (region instanceof Number n) regionId = n.longValue();
        }
        return ApiResponse.ok(service.overview(month, role, repId, regionId));
    }
}
