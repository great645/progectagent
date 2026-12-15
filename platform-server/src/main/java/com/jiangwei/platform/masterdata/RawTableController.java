package com.jiangwei.platform.masterdata;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/master-data")
@RequiredArgsConstructor
public class RawTableController {

    private final RawTableService service;

    @GetMapping("/raw-tables")
    public ApiResponse<List<Map<String, Object>>> tables() {
        StpUtil.checkLogin();
        return ApiResponse.ok(service.listTables(currentRole()));
    }

    @GetMapping("/raw/{key}")
    public ApiResponse<Map<String, Object>> table(
            @PathVariable String key,
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        StpUtil.checkLogin();
        return ApiResponse.ok(service.readTable(key, limit, offset, currentRole()));
    }

    private String currentRole() {
        Object role = StpUtil.getSession().get("role");
        return role == null ? null : String.valueOf(role);
    }
}
