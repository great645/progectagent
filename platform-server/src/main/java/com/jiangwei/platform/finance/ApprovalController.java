package com.jiangwei.platform.finance;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/approvals")
@RequiredArgsConstructor
public class ApprovalController {

    private final ApprovalService service;

    @GetMapping("/pending")
    public ApiResponse<List<Map<String, Object>>> pending() {
        StpUtil.checkLogin();
        String role = String.valueOf(StpUtil.getSession().get("role"));
        return ApiResponse.ok(service.pending(StpUtil.getLoginIdAsLong(), role));
    }

    @PostMapping("/{id}/action")
    public ApiResponse<Map<String, Object>> action(@PathVariable long id,
                                                   @RequestBody Map<String, String> body) {
        StpUtil.checkLogin();
        String role = String.valueOf(StpUtil.getSession().get("role"));
        return ApiResponse.ok(service.act(id,
                body == null ? null : body.get("decision"),
                body == null ? null : body.get("comment"),
                StpUtil.getLoginIdAsLong(), role));
    }
}
