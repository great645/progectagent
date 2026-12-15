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
    public ApiResponse<List<Map<String, Object>>> list(
            @RequestParam(required = false) String scope) {
        StpUtil.checkLogin();
        return ApiResponse.ok(service.list(scope));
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
        return ApiResponse.ok(service.approve(id,
                body == null ? null : body.get("decision"),
                body == null ? null : body.get("comment")));
    }
}
