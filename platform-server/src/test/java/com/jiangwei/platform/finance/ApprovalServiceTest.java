package com.jiangwei.platform.finance;

import com.jiangwei.platform.audit.AuditLogService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ApprovalService P0：状态机/CAS/审批人校验/无步骤兜底")
class ApprovalServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private FinanceService financeService;
    @Mock
    private AuditLogService auditLogService;

    @InjectMocks
    private ApprovalService service;

    private ResponseStatusException expectStatus(Runnable action, HttpStatus status) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, action::run);
        assertEquals(status, e.getStatusCode());
        return e;
    }

    @Test
    @DisplayName("act: decision 非法 → 400")
    void rejectsInvalidDecision() {
        expectStatus(() -> service.act(1L, "MAYBE", "", 5L, "FINANCE"), HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("act: 已结束审批单（APPROVED/REJECTED）不可再操作 → 409")
    void rejectsNonPendingApproval() {
        when(jdbcTemplate.queryForList(contains("FROM public.biz_approval WHERE id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "approval_no", "AP-1", "status", "APPROVED",
                        "current_step", 2, "total_steps", 2)));
        expectStatus(() -> service.act(1L, "APPROVED", "", 5L, "FINANCE"), HttpStatus.CONFLICT);
    }

    @Test
    @DisplayName("act: 无步骤行时非 ADMIN 拒绝 → 403")
    void noStepsNonAdminRejected() {
        when(jdbcTemplate.queryForList(contains("FROM public.biz_approval WHERE id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "approval_no", "AP-2026-001", "status", "PENDING",
                        "current_step", 1, "total_steps", 1)));
        when(jdbcTemplate.queryForList(contains("FROM public.biz_approval_step"), any(Object[].class)))
                .thenReturn(List.of());
        expectStatus(() -> service.act(1L, "APPROVED", "", 5L, "FINANCE"), HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("act: 无步骤行时 ADMIN 兜底并通过、写审计")
    void noStepsAdminFallback() {
        when(jdbcTemplate.queryForList(contains("FROM public.biz_approval WHERE id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "approval_no", "AP-2026-001", "status", "PENDING",
                        "current_step", 1, "total_steps", 1, "biz_type", "CREDIT_LIMIT")));
        when(jdbcTemplate.queryForList(contains("FROM public.biz_approval_step"), any(Object[].class)))
                .thenReturn(List.of());
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);

        Map<String, Object> result = service.act(1L, "APPROVED", "管理员兜底", 1003L, "ADMIN");
        assertEquals("APPROVED", result.get("status"));
        assertEquals(true, result.get("fallback"));
        verify(auditLogService).log(eq("APPROVAL_ACTION"), eq("biz_approval"), eq(1L),
                contains("兜底"));
    }

    @Test
    @DisplayName("act: 步骤 approver_id 指定他人 → 403")
    void specifiedApproverMismatch() {
        when(jdbcTemplate.queryForList(contains("FROM public.biz_approval WHERE id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "approval_no", "AP-1", "status", "PENDING",
                        "current_step", 1, "total_steps", 1)));
        when(jdbcTemplate.queryForList(contains("FROM public.biz_approval_step"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 11L, "step_no", 1, "step_role", "FINANCE",
                        "status", "PENDING", "approver_id", 60L)));
        when(jdbcTemplate.queryForList(contains("SELECT id FROM org.employee WHERE user_id"),
                eq(Long.class), any(Object[].class))).thenReturn(List.of(50L));
        expectStatus(() -> service.act(1L, "APPROVED", "", 5L, "FINANCE"), HttpStatus.FORBIDDEN);
    }

    @Test
    @DisplayName("act: 当前步骤已处理 → 409")
    void stepAlreadyProcessed() {
        when(jdbcTemplate.queryForList(contains("FROM public.biz_approval WHERE id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "approval_no", "AP-1", "status", "PENDING",
                        "current_step", 1, "total_steps", 1)));
        when(jdbcTemplate.queryForList(contains("FROM public.biz_approval_step"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 11L, "step_no", 1, "step_role", "FINANCE",
                        "status", "APPROVED")));
        expectStatus(() -> service.act(1L, "APPROVED", "", 5L, "FINANCE"), HttpStatus.CONFLICT);
    }

    @Test
    @DisplayName("act: 角色兜底匹配可审批，CAS 影响行数为 0 → 409")
    void staleStepCasConflict() {
        when(jdbcTemplate.queryForList(contains("FROM public.biz_approval WHERE id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "approval_no", "AP-1", "status", "PENDING",
                        "current_step", 1, "total_steps", 1)));
        when(jdbcTemplate.queryForList(contains("FROM public.biz_approval_step"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 11L, "step_no", 1, "step_role", "FINANCE",
                        "status", "PENDING")));
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(0);
        expectStatus(() -> service.act(1L, "APPROVED", "", 0L, "FINANCE"), HttpStatus.CONFLICT);
    }

    @Test
    @DisplayName("act: 驳回为终态并写审计")
    void rejectTerminal() {
        when(jdbcTemplate.queryForList(contains("FROM public.biz_approval WHERE id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "approval_no", "AP-1", "status", "PENDING",
                        "current_step", 1, "total_steps", 2)));
        when(jdbcTemplate.queryForList(contains("FROM public.biz_approval_step"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 11L, "step_no", 1, "step_role", "FINANCE",
                        "status", "PENDING")));
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForList(contains("SELECT id FROM org.employee WHERE user_id"),
                eq(Long.class), any(Object[].class))).thenReturn(List.of(50L));
        when(jdbcTemplate.queryForList(contains("COALESCE(display_name, username)"),
                eq(String.class), any(Object[].class))).thenReturn(List.of("陈静"));

        Map<String, Object> result = service.act(1L, "REJECTED", "金额有误", 5L, "FINANCE");
        assertEquals("REJECTED", result.get("status"));
        verify(auditLogService).log(eq("APPROVAL_ACTION"), eq("biz_approval"), eq(1L),
                contains("REJECTED"));
        assertTrue(String.valueOf(result.get("comment")).contains("金额有误"));
    }

    @Test
    @DisplayName("act: OA 类型通用审批单不允许走通用审批接口（避免与 OA 重复审批）")
    void rejectsOaLinkedGenericApproval() {
        when(jdbcTemplate.queryForList(contains("FROM public.biz_approval WHERE id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "approval_no", "AP-OA-1", "status", "PENDING",
                        "current_step", 1, "total_steps", 1, "biz_type", "OA_REQUEST", "biz_id", 5L,
                        "type", "OA_REQUEST")));
        expectStatus(() -> service.act(1L, "APPROVED", "", 5L, "FINANCE"), HttpStatus.CONFLICT);
        verify(jdbcTemplate, never()).update(anyString(), any(Object[].class));
        verify(auditLogService, never()).log(anyString(), anyString(), any(), anyString());
    }
}
