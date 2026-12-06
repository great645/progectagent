package com.jiangwei.platform.masterdata;

import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/terminal-warning")
@RequiredArgsConstructor
public class TerminalWarningController {

    private final TerminalWarningDiagnosisService service;

    @GetMapping("/records")
    public ApiResponse<List<Map<String, Object>>> records() {
        cn.dev33.satoken.stp.StpUtil.checkLogin();
        return ApiResponse.ok(service.records());
    }

    @PostMapping("/{id}/diagnose")
    public ApiResponse<Map<String, Object>> diagnose(@PathVariable Long id) {
        cn.dev33.satoken.stp.StpUtil.checkLogin();
        return ApiResponse.ok(service.diagnose(id));
    }

    @PostMapping("/generate")
    public ApiResponse<Map<String, Object>> generate() {
        cn.dev33.satoken.stp.StpUtil.checkLogin();
        int count = service.generateDailyDescriptions();
        return ApiResponse.ok(Map.of("generated", count));
    }
}
