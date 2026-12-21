package com.jiangwei.platform.oa;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.finance.PayrollWorkflowService;
import com.jiangwei.platform.org.ApprovalRouteService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.sql.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("OaRequestService P0：建单校验/审批状态机/权限/自批")
class OaRequestServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private ApprovalRouteService approvalRouteService;
    @Mock
    private PayrollWorkflowService payrollWorkflowService;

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

    private Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private void stubApproveBase(Map<String, Object> requestRow) {
        when(jdbcTemplate.queryForList(contains("FROM oa.request WHERE id"), any(Object[].class)))
                .thenReturn(List.of(requestRow));
        when(jdbcTemplate.queryForList(contains("FROM oa.request_step"), any(Object[].class)))
                .thenReturn(List.of(row("id", 11L, "step_no", 1, "status", "PENDING", "approver_id", 50L)));
        when(jdbcTemplate.queryForList(contains("WHERE user_id = ?"), any(Object[].class)))
                .thenReturn(List.of(row("id", 50L, "name", "审核人", "status", "ACTIVE")));
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1);
        when(jdbcTemplate.queryForObject(contains("MAX(step_no)"), eq(Integer.class), any(Object[].class)))
                .thenReturn(1);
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

    @Test
    @DisplayName("create: 晋升必须填写合法目标岗位/职级")
    void createPromotionRequiresTargets() {
        expectStatus(() -> service.create(Map.of("requestType", "PROMOTION", "title", "晋升")),
                HttpStatus.BAD_REQUEST);
        expectStatus(() -> service.create(Map.of("requestType", "PROMOTION", "title", "晋升",
                "targetPositionId", 7, "targetJobLevel", "P3")), HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("create: 调薪必须填写合法金额/类型/期间")
    void createSalaryRequiresValidFields() {
        expectStatus(() -> service.create(Map.of("requestType", "SALARY_ADJUST", "title", "调薪",
                "adjustmentType", "SALARY", "periodMonth", "2026-11")), HttpStatus.BAD_REQUEST);
        expectStatus(() -> service.create(Map.of("requestType", "SALARY_ADJUST", "title", "调薪",
                "targetAmount", -1, "adjustmentType", "SALARY", "periodMonth", "2026-11")), HttpStatus.BAD_REQUEST);
        expectStatus(() -> service.create(Map.of("requestType", "SALARY_ADJUST", "title", "调薪",
                "targetAmount", 100, "adjustmentType", "UNKNOWN", "periodMonth", "2026-11")), HttpStatus.BAD_REQUEST);
        expectStatus(() -> service.create(Map.of("requestType", "SALARY_ADJUST", "title", "调薪",
                "targetAmount", 100, "adjustmentType", "SALARY", "periodMonth", "2026-13")), HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("create: 权限申请必须填写权限码")
    void createPermissionRequiresCode() {
        expectStatus(() -> service.create(Map.of("requestType", "PERMISSION", "title", "权限")),
                HttpStatus.BAD_REQUEST);
        expectStatus(() -> service.create(Map.of("requestType", "PERMISSION", "title", "权限",
                "permissionCode", "x")), HttpStatus.BAD_REQUEST);
    }

    @Test
    @DisplayName("create: 晋升目标职级必须与目标岗位职级一致")
    void createPromotionRejectsPositionLevelMismatch() {
        when(jdbcTemplate.queryForList(contains("FROM org.employee"), any(Object[].class)))
                .thenReturn(List.of(row("id", 88L, "name", "张三", "department_id", 6L,
                        "status", "ACTIVE", "position_id", 1L, "job_level", "P5", "manager_id", null, "user_id", 5L)));
        when(jdbcTemplate.queryForList(contains("FROM org.position WHERE id"), any(Object[].class)))
                .thenReturn(List.of(row("id", 7L, "code", "P-SALES-MGR", "name", "大区经理",
                        "job_level", "P6", "status", "ACTIVE")));
        SaSession session = session("MEMBER");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            stp.when(StpUtil::getSession).thenReturn(session);
            expectStatus(() -> service.create(Map.of("requestType", "PROMOTION", "title", "晋升",
                    "targetPositionId", 7, "targetJobLevel", "P5")), HttpStatus.BAD_REQUEST);
        }
    }

    @Test
    @DisplayName("create: P7 晋升要求直属上级为 CEO（汇报关系校验）")
    void createPromotionP7RequiresCeoManager() {
        when(jdbcTemplate.queryForList(contains("FROM org.employee"), any(Object[].class)))
                .thenReturn(List.of(row("id", 88L, "name", "张三", "department_id", 6L,
                        "status", "ACTIVE", "position_id", 1L, "job_level", "P6", "manager_id", 11L, "user_id", 5L)));
        when(jdbcTemplate.queryForList(contains("FROM org.position WHERE id"), any(Object[].class)))
                .thenReturn(List.of(row("id", 12L, "code", "P-DEPT-HEAD", "name", "部门负责人",
                        "job_level", "P7", "status", "ACTIVE")));
        when(jdbcTemplate.queryForList(contains("WHERE employee_no = ?"), eq(Long.class), any(Object[].class)))
                .thenReturn(List.of(9L));
        SaSession session = session("MEMBER");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            stp.when(StpUtil::getSession).thenReturn(session);
            expectStatus(() -> service.create(Map.of("requestType", "PROMOTION", "title", "晋升",
                    "targetPositionId", 12, "targetJobLevel", "P7")), HttpStatus.BAD_REQUEST);
        }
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
            verify(auditLogService).logStrict(eq("OA_APPROVE"), eq("oa.request"), eq(1L), anyString());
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

    @Test
    @DisplayName("approve: 晋升终审回写员工岗位/职级并写变更历史与审计")
    void approveFinalPromotionWritesBack() {
        Map<String, Object> request = row("id", 1L, "request_no", "OA-P1", "request_type", "PROMOTION",
                "title", "晋升申请", "content", "晋升", "status", "PENDING",
                "current_step", 1, "total_steps", 1, "applicant_id", 99L, "applicant_employee_id", 88L,
                "target_position_id", 7L, "target_job_level", "P6");
        stubApproveBase(request);
        when(jdbcTemplate.queryForList(contains("FROM org.employee_change"), eq(Long.class), any(Object[].class)))
                .thenReturn(List.of());
        when(jdbcTemplate.queryForList(contains("FROM org.employee WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(row("id", 88L, "employee_no", "E-088", "name", "张三", "status", "ACTIVE",
                        "position_id", 1L, "job_level", "P5", "manager_id", null, "user_id", 99L)));
        when(jdbcTemplate.queryForList(contains("FROM org.position WHERE id"), any(Object[].class)))
                .thenReturn(List.of(row("id", 7L, "code", "P-SALES-MGR", "name", "大区经理",
                        "job_level", "P6", "status", "ACTIVE")));
        when(jdbcTemplate.queryForObject(contains("INSERT INTO org.employee_change"),
                eq(Long.class), any(Object[].class))).thenReturn(77L);
        SaSession session = session("DEPT_MANAGER");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            Map<String, Object> result = service.approve(1L, "APPROVED", "同意晋升");
            assertEquals("APPROVED", result.get("status"));
            assertEquals("EMPLOYEE_PROMOTION", result.get("writebackType"));
            assertEquals(77L, result.get("writebackRefId"));
            assertEquals("APPLIED", result.get("writebackStatus"));
            verify(jdbcTemplate).update(contains("UPDATE org.employee SET position_id"),
                    eq(7L), eq("P6"), eq(88L));
            verify(auditLogService).logStrict(eq("OA_PROMOTION_WRITEBACK"), eq("org.employee"), eq(88L),
                    contains("afterPosition=7"));
        }
    }

    @Test
    @DisplayName("approve: 调薪终审创建 PENDING_FINANCE 工资调整（sourceType=OA，sourceId=申请 id）")
    void approveFinalSalaryCreatesAdjustment() {
        Map<String, Object> request = row("id", 1L, "request_no", "OA-S1", "request_type", "SALARY_ADJUST",
                "title", "调薪申请", "content", "绩效调薪", "status", "PENDING",
                "current_step", 1, "total_steps", 1, "applicant_id", 99L, "applicant_employee_id", 88L,
                "target_amount", new BigDecimal("1000.00"), "adjustment_type", "SALARY",
                "period_month", Date.valueOf("2026-11-01"));
        stubApproveBase(request);
        when(jdbcTemplate.queryForList(contains("FROM fin.payroll_adjustment"), any(Object[].class)))
                .thenReturn(List.of());
        when(jdbcTemplate.queryForList(contains("FROM org.employee WHERE id = ? FOR UPDATE"), any(Object[].class)))
                .thenReturn(List.of(row("id", 88L, "name", "张三", "status", "ACTIVE", "user_id", 99L)));
        when(payrollWorkflowService.createAdjustmentFromSource(eq(88L), eq(99L), eq("2026-11"),
                eq("SALARY"), eq(new BigDecimal("1000.00")), anyString(), eq("OA"), eq(1L)))
                .thenReturn(row("id", 300L, "adjustmentNo", "PA-202611-000001",
                        "status", "PENDING_FINANCE", "existing", false));
        SaSession session = session("DEPT_MANAGER");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            Map<String, Object> result = service.approve(1L, "APPROVED", "同意");
            assertEquals("APPROVED", result.get("status"));
            assertEquals("PAYROLL_ADJUSTMENT", result.get("writebackType"));
            assertEquals(300L, result.get("writebackRefId"));
            assertEquals("PENDING_FINANCE", result.get("writebackStatus"));
            assertTrue(String.valueOf(result.get("writebackDetail")).contains("PA-202611-000001"));
            verify(payrollWorkflowService).createAdjustmentFromSource(eq(88L), eq(99L), eq("2026-11"),
                    eq("SALARY"), eq(new BigDecimal("1000.00")), anyString(), eq("OA"), eq(1L));
            verify(auditLogService).logStrict(eq("OA_SALARY_WRITEBACK"), eq("fin.payroll_adjustment"), eq(300L),
                    contains("sourceType=OA,sourceId=1"));
        }
    }

    @Test
    @DisplayName("approve: 同一 OA 已有工资调整单时幂等复用，不重复创建")
    void approveFinalSalaryIdempotentExistingAdjustment() {
        Map<String, Object> request = row("id", 1L, "request_no", "OA-S1", "request_type", "SALARY_ADJUST",
                "title", "调薪申请", "status", "PENDING", "current_step", 1, "total_steps", 1,
                "applicant_id", 99L, "applicant_employee_id", 88L,
                "target_amount", new BigDecimal("1000.00"), "adjustment_type", "SALARY",
                "period_month", Date.valueOf("2026-11-01"));
        stubApproveBase(request);
        when(jdbcTemplate.queryForList(contains("FROM fin.payroll_adjustment"), any(Object[].class)))
                .thenReturn(List.of(row("id", 301L, "adjustment_no", "PA-202611-000099",
                        "status", "APPROVED")));
        SaSession session = session("DEPT_MANAGER");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            Map<String, Object> result = service.approve(1L, "APPROVED", "同意");
            assertEquals("PAYROLL_ADJUSTMENT", result.get("writebackType"));
            assertEquals(301L, result.get("writebackRefId"));
            assertEquals("APPROVED", result.get("writebackStatus"));
            verify(payrollWorkflowService, never()).createAdjustmentFromSource(
                    anyLong(), any(), anyString(), anyString(), any(BigDecimal.class),
                    anyString(), anyString(), anyLong());
        }
    }

    @Test
    @DisplayName("approve: 请假终审只记录审批结果与审计，不伪造考勤")
    void approveFinalLeaveRecordsOnly() {
        Map<String, Object> request = row("id", 1L, "request_no", "OA-L1", "request_type", "LEAVE",
                "title", "年假", "status", "PENDING", "current_step", 1, "total_steps", 1,
                "applicant_id", 99L, "applicant_employee_id", 88L,
                "start_date", Date.valueOf("2026-12-20"), "end_date", Date.valueOf("2026-12-21"),
                "days", new BigDecimal("2"));
        stubApproveBase(request);
        SaSession session = session("DEPT_MANAGER");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            Map<String, Object> result = service.approve(1L, "APPROVED", "同意");
            assertEquals("LEAVE_RECORD", result.get("writebackType"));
            assertEquals("RECORDED", result.get("writebackStatus"));
            assertTrue(String.valueOf(result.get("writebackDetail")).contains("不生成考勤"));
            verify(auditLogService).logStrict(eq("OA_LEAVE_RECORD"), eq("oa.request"), eq(1L), contains("不生成考勤"));
            ArgumentCaptor<String> sqls = ArgumentCaptor.forClass(String.class);
            verify(jdbcTemplate, org.mockito.Mockito.atLeastOnce()).update(sqls.capture(), any(Object[].class));
            assertTrue(sqls.getAllValues().stream().noneMatch(s -> s.contains("INSERT INTO org.employee_change")
                    || s.contains("INSERT INTO fin.payroll_adjustment")));
        }
    }

    @Test
    @DisplayName("approve: 权限申请终审只记录并明确未实际授权")
    void approveFinalPermissionRecordsOnly() {
        Map<String, Object> request = row("id", 1L, "request_no", "OA-P1", "request_type", "PERMISSION",
                "title", "导出权限", "status", "PENDING", "current_step", 1, "total_steps", 1,
                "applicant_id", 99L, "applicant_employee_id", 88L, "permission_code", "FIN_VOUCHER_EXPORT");
        stubApproveBase(request);
        SaSession session = session("DEPT_MANAGER");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            Map<String, Object> result = service.approve(1L, "APPROVED", "同意");
            assertEquals("PERMISSION_RECORD", result.get("writebackType"));
            assertEquals("RECORDED", result.get("writebackStatus"));
            assertTrue(String.valueOf(result.get("writebackDetail")).contains("未实际授权"));
            verify(auditLogService).logStrict(eq("OA_PERMISSION_RECORD"), eq("oa.request"), eq(1L),
                    contains("未实际授权"));
        }
    }

    @Test
    @DisplayName("approve: 回写校验失败时不落审批终态（整体事务回滚）")
    void approveFinalWritebackFailureDoesNotApprove() {
        Map<String, Object> request = row("id", 1L, "request_no", "OA-P-OLD", "request_type", "PROMOTION",
                "title", "旧版晋升", "status", "PENDING", "current_step", 1, "total_steps", 1,
                "applicant_id", 99L, "applicant_employee_id", 88L);
        stubApproveBase(request);
        Map<String, Object> result = null;
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            SaSession session = session("DEPT_MANAGER");
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            expectStatus(() -> service.approve(1L, "APPROVED", "同意"), HttpStatus.UNPROCESSABLE_ENTITY);
        }
        ArgumentCaptor<String> sqls = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate, org.mockito.Mockito.atLeastOnce()).update(sqls.capture(), any(Object[].class));
        assertTrue(sqls.getAllValues().stream().noneMatch(s -> s.contains("writeback_type = ?")));
        verify(auditLogService, never()).logStrict(eq("OA_APPROVE"), eq("oa.request"), eq(1L), anyString());
    }

    @Test
    @DisplayName("approve: 终审 CAS 影响行数为 0 → 409")
    void approveFinalCasConflict() {
        Map<String, Object> request = row("id", 1L, "request_no", "OA-L2", "request_type", "LEAVE",
                "title", "年假", "status", "PENDING", "current_step", 1, "total_steps", 1,
                "applicant_id", 99L, "applicant_employee_id", 88L,
                "start_date", Date.valueOf("2026-12-20"), "end_date", Date.valueOf("2026-12-20"),
                "days", new BigDecimal("1"));
        stubApproveBase(request);
        when(jdbcTemplate.update(anyString(), any(Object[].class))).thenReturn(1, 0);
        SaSession session = session("DEPT_MANAGER");
        try (MockedStatic<StpUtil> stp = mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getSession).thenReturn(session);
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(5L);
            expectStatus(() -> service.approve(1L, "APPROVED", "同意"), HttpStatus.CONFLICT);
        }
    }
}
