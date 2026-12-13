package com.jiangwei.platform.oa;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/oa")
@RequiredArgsConstructor
public class OaRequestController {

    private final OaRequestService service;

    @GetMapping("/requests")
    public ApiResponse<List<Map<String, Object>>> list() {
        StpUtil.checkLogin();
        return ApiResponse.ok(service.list());
    }

    @PostMapping("/requests")
    public ApiResponse<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        StpUtil.checkLogin();
        return ApiResponse.ok(service.create(body));
    }

    @PostMapping("/requests/{id}/approve")
    public ApiResponse<Map<String, Object>> approve(@PathVariable long id,
                                                    @RequestBody Map<String, String> body) {
        StpUtil.checkLogin();
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if (!"ADMIN".equals(role) && !"MANAGEMENT".equals(role) && !"SALES_MANAGER".equals(role)
                && !"FINANCE".equals(role) && !"SUPPLY_CHAIN".equals(role)
                && !"DEPT_MANAGER".equals(role) && !"HR".equals(role)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "仅部门主管/管理层可审批 OA");
        }
        return ApiResponse.ok(service.approve(id,
                body.getOrDefault("decision", "APPROVED"),
                body.getOrDefault("comment", "")));
    }
}
