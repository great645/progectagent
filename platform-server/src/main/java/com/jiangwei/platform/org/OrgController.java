package com.jiangwei.platform.org;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/org")
@RequiredArgsConstructor
public class OrgController {

    private final OrgService service;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview() {
        StpUtil.checkLogin();
        return ApiResponse.ok(service.overview());
    }

    @GetMapping("/employees")
    public ApiResponse<List<Map<String, Object>>> employees(
            @RequestParam(required = false) String keyword) {
        StpUtil.checkLogin();
        return ApiResponse.ok(service.employees(keyword));
    }

    @PostMapping("/employees")
    public ApiResponse<Map<String, Object>> createEmployee(@RequestBody Map<String, Object> body) {
        requireWrite();
        return ApiResponse.ok(service.createEmployee(body));
    }

    @PutMapping("/employees/{id}")
    public ApiResponse<Map<String, Object>> updateEmployee(
            @PathVariable long id, @RequestBody Map<String, Object> body) {
        requireWrite();
        return ApiResponse.ok(service.updateEmployee(id, body));
    }

    private void requireWrite() {
        StpUtil.checkLogin();
        Object role = StpUtil.getSession().get("role");
        if (!"ADMIN".equals(String.valueOf(role)) && !"MANAGEMENT".equals(String.valueOf(role))
                && !"HR".equals(String.valueOf(role))) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "仅管理员、管理层或 HR 可维护组织");
        }
    }
}
