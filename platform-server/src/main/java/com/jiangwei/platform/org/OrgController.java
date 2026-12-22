package com.jiangwei.platform.org;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Set;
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
        Map<String, Object> overview = new LinkedHashMap<>(service.overview());
        if (!canMaintain() && overview.get("employees") instanceof List<?> employees) {
            overview.put("employees", directory(employees));
        }
        return ApiResponse.ok(overview);
    }

    @GetMapping("/employees")
    public ApiResponse<List<Map<String, Object>>> employees(
            @RequestParam(required = false) String keyword) {
        StpUtil.checkLogin();
        var employees = service.employees(keyword);
        return ApiResponse.ok(canMaintain() ? employees : directory(employees));
    }

    @GetMapping("/employees/{id}/impact")
    public ApiResponse<Map<String, Object>> impact(@PathVariable long id) {
        requireWrite();
        return ApiResponse.ok(service.impact(id));
    }

    @GetMapping("/employees/{id}/accounts")
    public ApiResponse<List<Map<String, Object>>> accounts(@PathVariable long id) {
        requireAccountAdmin();
        return ApiResponse.ok(service.availableAccounts(id));
    }

    @GetMapping("/employees/{id}/promotions")
    public ApiResponse<List<Map<String, Object>>> promotions(@PathVariable long id) {
        requireWrite();
        return ApiResponse.ok(service.promotions(id));
    }

    private void requireAccountAdmin() {
        StpUtil.checkLogin();
        if (!"ADMIN".equals(StpUtil.getSession().get("role"))) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "系统账号绑定须由平台管理员核实");
        }
    }

    @PostMapping("/employees")
    public ApiResponse<Map<String, Object>> createEmployee(@RequestBody Map<String, Object> body) {
        requireWrite();
        if (body.containsKey("userId")) requireAccountAdmin();
        return ApiResponse.ok(service.createEmployee(body));
    }

    @PutMapping("/employees/{id}")
    public ApiResponse<Map<String, Object>> updateEmployee(
            @PathVariable long id, @RequestBody Map<String, Object> body) {
        requireWrite();
        if (body.containsKey("userId")) requireAccountAdmin();
        return ApiResponse.ok(service.updateEmployee(id, body));
    }

    // Directory readers need reporting lines, not personnel records or account identifiers.
    static List<Map<String, Object>> directory(List<?> employees) {
        var fields = Set.of("id", "employee_no", "name", "department_id", "department_name",
                "position_id", "position_name", "manager_id", "manager_name", "status");
        return employees.stream().map(employee -> {
            Map<String, Object> result = new LinkedHashMap<>();
            if (employee instanceof Map<?, ?> row) {
                for (String key : fields) {
                    if (row.containsKey(key)) result.put(key, row.get(key));
                }
            }
            return result;
        }).toList();
    }

    private boolean canMaintain() {
        return Set.of("ADMIN", "MANAGEMENT", "HR").contains(String.valueOf(StpUtil.getSession().get("role")));
    }

    private void requireWrite() {
        StpUtil.checkLogin();
        if (!canMaintain()) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "仅管理员、管理层或 HR 可维护组织");
        }
    }
}
