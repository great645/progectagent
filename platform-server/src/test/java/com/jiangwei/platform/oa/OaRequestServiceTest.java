package com.jiangwei.platform.oa;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.org.ApprovalRouteService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("OaRequestService P0：建单校验/审批状态机/权限/自批")
class OaRequestServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private ApprovalRouteService approvalRouteService;

    @InjectMocks
    private OaRequestService service;

    private ResponseStatusException expectStatus(Runnable action, HttpStatus status) {
        ResponseStatusException e = assertThrows(ResponseStatusException.class, action::run);
        assertEquals(status, e.getStatusCode());
        return e;
    }

    private SaSession session(String role) {
        SaSession session = mock(SaSession.class);
        when(session.get("role")).thenReturn(role);
        return session;
    }

    // ---------- create 校验 ----------

    @Test
    @DisplayName("create: 类型白名单拒绝未知类型")
    void createRejectsUnknownType() {
        Map<String, Object> body = Map.of("requestType", "HACK", "title", "x");
        expectStatus(() -> service.create(body), HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("create: 标题为空 / 字符串 null 被拒绝")
    void createRejectsBlankTitle() {
        Map<String, Object> body1 = Map.of("requestType", "LEAVE", "title", "  ");
        expectStatus(() -> service.create(body1), HttpStatus.BAD_REQUEST);
        Map<String, Object> body2 = Map.of("requestType", "LEAVE", "title", "null");
        expectStatus(() -> service.create(body2), HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("create: 请假缺日期、起止倒置、天数超范围被拒绝")
    void createValidatesLeaveDatesAndDays() {
        Map<String, Object> noDate = Map.of("requestType", "LEAVE", "title", "年假");
        expectStatus(() -> service.create(noDate), HttpStatus.BAD_REQUEST);

        Map<String, Object> reversed = Map.of("requestType", "LEAVE", "title", "年假",
                "startDate", "2026-12-21", "endDate", "2026-12-20", "days", 1);
        expectStatus(() -> service.create(reversed), HttpStatus.BAD_REQUEST);

        Map<String, Object> tooMany = Map.of("requestType", "LEAVE", "title", "年假",
                "startDate", "2026-12-20", "endDate", "2026-12-21", "days", 5);
        expectStatus(() -> service.create(tooMany), HttpStatus.BAD_REQUEST);

        Map<String, Object> negative = Map.of("requestType", "LEAVE", "title", "年假",
                "startDate", "2026-12-20", "endDate", "2026-12-21", "days", -1);
        expectStatus(() -> service.create(negative), HttpStatus.BAD_REQUEST);
    }

    // ---------- approve 状态机/权限 ----------

    @Test
    @DisplayName("approve: decision 枚举非法 → 400")
    void approveRejectsInvalidDecision() {
        expectStatus(() -> service.approve(1L, "MAYBE", ""), HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("approve: 已处理申请不可再次操作 → 409")
    void approveRejectsNonPending() {
        when(jdbcTemplate.queryForList(contains("FROM oa.request WHERE id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "status", "APPROVED", "current_step", 2, "total_steps", 2)));
        expectStatus(() -> service.approve(1L, "APPROVED", ""), HttpStatus.CONFLICT);
    }

    @Test
    @DisplayName("approve: approver_id 为空时非 ADMIN 拒绝（仅管理员兜底）")
    void approveEmptyApproverOnlyAdmin() {
        when(jdbcTemplate.queryForList(contains("FROM oa.request WHERE id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "status", "PENDING", "current_step", 1, "total_steps", 2)));
        when(jdbcTemplate.queryForList(contains("FROM oa.request_step"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 11L, "step_no", 1, "status", "PENDING")));
        when(jdbcTemplate.queryForList(contains("FROM org.employee"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 50L, "name", "张三", "department_id", 5L, "status", "ACTIVE")));
        SaSession session = session("MEMBER");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            expectStatus(() -> service.approve(1L, "APPROVED", "同意"), HttpStatus.FORBIDDEN);
        }
    }

    @Test
    @DisplayName("approve: 指定审批人不是当前用户 → 403")
    void approveWrongApprover() {
        when(jdbcTemplate.queryForList(contains("FROM oa.request WHERE id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "status", "PENDING", "current_step", 1, "total_steps", 2,
                        "applicant_id", 99L, "applicant_employee_id", 88L)));
        when(jdbcTemplate.queryForList(contains("FROM oa.request_step"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 11L, "step_no", 1, "status", "PENDING", "approver_id", 60L)));
        when(jdbcTemplate.queryForList(contains("FROM org.employee"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 50L, "name", "张三", "department_id", 5L, "status", "ACTIVE")));
        SaSession session = session("DEPT_MANAGER");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            expectStatus(() -> service.approve(1L, "APPROVED", "同意"), HttpStatus.FORBIDDEN);
        }
    }

    @Test
    @DisplayName("approve: 自批申请 → 403")
    void approveRejectsSelfApproval() {
        when(jdbcTemplate.queryForList(contains("FROM oa.request WHERE id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "status", "PENDING", "current_step", 1, "total_steps", 2,
                        "applicant_id", 5L, "applicant_employee_id", 50L)));
        when(jdbcTemplate.queryForList(contains("FROM oa.request_step"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 11L, "step_no", 1, "status", "PENDING", "approver_id", 50L)));
        when(jdbcTemplate.queryForList(contains("FROM org.employee"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 50L, "name", "张三", "department_id", 5L, "status", "ACTIVE")));
        SaSession session = session("DEPT_MANAGER");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            expectStatus(() -> service.approve(1L, "APPROVED", "同意"), HttpStatus.FORBIDDEN);
        }
    }

    @Test
    @DisplayName("approve: 通过当前节点后推进到下一步（CAS 影响行数校验）")
    void approveAdvancesStep() {
        when(jdbcTemplate.queryForList(contains("FROM oa.request WHERE id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "request_no", "OA-1", "status", "PENDING",
                        "current_step", 1, "total_steps", 2, "applicant_id", 99L, "applicant_employee_id", 88L)));
        when(jdbcTemplate.queryForList(contains("FROM oa.request_step"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 11L, "step_no", 1, "status", "PENDING", "approver_id", 50L)));
        when(jdbcTemplate.queryForList(contains("FROM org.employee"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 50L, "name", "张三", "department_id", 5L, "status", "ACTIVE")));
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForObject(contains("MAX(step_no)"), eq(Integer.class), any(Object[].class)))
                .thenReturn(2);
        SaSession session = session("DEPT_MANAGER");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            Map<String, Object> result = service.approve(1L, "APPROVED", "同意");
            assertEquals("PENDING", result.get("status"));
            assertEquals(2, result.get("currentStep"));
            verify(auditLogService).log(eq("OA_APPROVE"), eq("oa.request"), eq(1L), anyString());
        }
    }

    @Test
    @DisplayName("approve: 驳回为终态（status=REJECTED）")
    void approveRejectsTerminal() {
        when(jdbcTemplate.queryForList(contains("FROM oa.request WHERE id"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 1L, "request_no", "OA-1", "status", "PENDING",
                        "current_step", 1, "total_steps", 2, "applicant_id", 99L, "applicant_employee_id", 88L)));
        when(jdbcTemplate.queryForList(contains("FROM oa.request_step"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 11L, "step_no", 1, "status", "PENDING", "approver_id", 50L)));
        when(jdbcTemplate.queryForList(contains("FROM org.employee"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 50L, "name", "张三", "department_id", 5L, "status", "ACTIVE")));
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForObject(contains("MAX(step_no)"), eq(Integer.class), any(Object[].class)))
                .thenReturn(2);
        SaSession session = session("DEPT_MANAGER");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            Map<String, Object> result = service.approve(1L, "REJECTED", "资料不足");
            assertEquals("REJECTED", result.get("status"));
        }
    }
}
