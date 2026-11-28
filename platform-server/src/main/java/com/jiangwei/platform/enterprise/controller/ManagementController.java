package com.jiangwei.platform.enterprise.controller;

import com.jiangwei.platform.enterprise.EnterpriseAccess;
import com.jiangwei.platform.enterprise.EnterpriseDashboardService;
import com.jiangwei.platform.enterprise.entity.BizApproval;
import com.jiangwei.platform.enterprise.repository.BizApprovalRepository;
import com.jiangwei.ragkb.dto.ApiResponse;
import com.jiangwei.ragkb.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/enterprise/management")
@RequiredArgsConstructor
public class ManagementController {

    private final EnterpriseDashboardService service;
    private final BizApprovalRepository approvalRepository;

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview() {
        EnterpriseAccess.requireAny("MANAGEMENT");
        return ApiResponse.ok(service.managementOverview());
    }

    @GetMapping("/approvals")
    public ApiResponse<List<Map<String, Object>>> approvals() {
        EnterpriseAccess.requireAny("MANAGEMENT");
        return ApiResponse.ok(service.approvals());
    }

    @PostMapping("/approvals/{id}/decision")
    public ApiResponse<Void> decide(@PathVariable Long id, @RequestParam String decision) {
        EnterpriseAccess.requireAny("MANAGEMENT");
        String status = decision == null ? "" : decision.trim().toUpperCase();
        if (!"APPROVED".equals(status) && !"REJECTED".equals(status)) {
            throw BizException.badRequest("decision 必须是 APPROVED 或 REJECTED");
        }
        BizApproval approval = approvalRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("审批单不存在"));
        if (!"PENDING".equals(approval.getStatus())) {
            throw BizException.badRequest("该审批已处理");
        }
        approval.setStatus(status);
        approvalRepository.save(approval);
        return ApiResponse.ok(null);
    }
}
