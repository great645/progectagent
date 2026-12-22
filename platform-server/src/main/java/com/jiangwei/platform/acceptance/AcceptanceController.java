package com.jiangwei.platform.acceptance;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/acceptance")
@RequiredArgsConstructor
public class AcceptanceController {

    private final AcceptanceService service;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview(@RequestParam(defaultValue="") String receipt,
            @RequestParam(defaultValue="") String month) {
        requireAccess();
        return ApiResponse.ok(service.overview(receipt.trim(),month));
    }

    @PostMapping("/recheck")
    public ApiResponse<Map<String, Object>> recheck(@RequestParam(defaultValue="") String month) {
        requireAccess();
        return ApiResponse.ok(service.recheck(month));
    }

    private void requireAccess() {
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"ADMIN".equals(role) && !"MANAGEMENT".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "仅管理员/管理层可查看验收报告");
        }
    }
}
