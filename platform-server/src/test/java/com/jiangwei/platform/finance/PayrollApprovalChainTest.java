package com.jiangwei.platform.finance;

import com.jiangwei.platform.audit.AuditLogService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("工资调整三级审批链：直属上级 -> 部门主管 -> 财务主管")
class PayrollApprovalChainTest {

    private final CurrentActor.Actor finance = new CurrentActor.Actor(20L, "chenjing", "陈静", "FINANCE");
    private final CurrentActor.Actor admin = new CurrentActor.Actor(1L, "admin", "管理员", "ADMIN");

    private Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private JdbcTemplate jdbc() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        return jdbc;
    }

    private void stubCreateQueries(JdbcTemplate jdbc, Map<String, Object> employee,
                                   Map<String, Object> deptLeader, Map<Long, Map<String, Object>> candidates,
                                   Map<String, Object> financeEmployee) {
        when(jdbc.queryForList(contains("FROM org.employee WHERE id = ?"), any(Object[].class)))
                .thenReturn(List.of(employee));
        when(jdbc.queryForList(contains("WITH RECURSIVE d AS"), any(Object[].class)))
                .thenReturn(deptLeader == null ? List.of() : List.of(deptLeader));
        when(jdbc.queryForList(contains("WHERE employee_no = ?"), any(Object[].class)))
                .thenReturn(financeEmployee == null ? List.of() : List.of(financeEmployee));
        when(jdbc.queryForList(contains("WHERE e.id = ? AND COALESCE(e.status"), any(Object[].class)))
                .thenAnswer(inv -> {
                    Object arg = inv.getArguments()[1];
                    Long id = arg instanceof Number n ? n.longValue() : null;
                    Map<String, Object> row = id == null ? null : candidates.get(id);
                    return row == null ? List.of() : List.of(row);
                });
        when(jdbc.queryForObject(contains("COUNT(*) FROM fin.payroll_adjustment"), eq(Long.class),
                any(Object[].class))).thenReturn(0L);
        when(jdbc.queryForObject(contains("nextval('fin.payroll_adjustment_no_seq')"), eq(Long.class),
                any(Object[].class))).thenReturn(100L);
        when(jdbc.queryForObject(contains("SELECT id FROM fin.payroll_adjustment WHERE adjustment_no"),
                eq(Long.class), any(Object[].class))).thenReturn(66L);
    }

    @Test
    @DisplayName("创建调整单：保存直属上级/部门主管预期审批人，初始状态为直属上级待审")
    void createAdjustmentResolvesThreeLevelChain() {
        JdbcTemplate jdbc = jdbc();
        AuditLogService audit = mock(AuditLogService.class);
        PayrollWorkflowService service = new PayrollWorkflowService(jdbc, audit, mock(FinExpenseService.class));
        Map<String, Object> employee = map("id", 8L, "name", "张磊", "user_id", 8L, "status", "ACTIVE",
                "manager_id", 9L, "department_id", 2L);
        Map<Long, Map<String, Object>> candidates = Map.of(
                9L, map("id", 9L, "name", "刘建国", "user_id", 22L),
                3L, map("id", 3L, "name", "李明", "user_id", 1L),
                1L, map("id", 1L, "name", "陈静", "user_id", 20L));
        stubCreateQueries(jdbc, employee, map("id", 3L, "name", "李明", "user_id", 1L),
                candidates, map("id", 1L, "name", "陈静", "user_id", 20L, "status", "ACTIVE"));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("employeeId", 8);
        body.put("periodMonth", "2026-12");
        body.put("adjustmentType", "BONUS");
        body.put("amount", 1000);
        body.put("reason", "月度奖金");
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            Map<String, Object> result = service.createAdjustment(body);
            assertEquals("PENDING_DIRECT_MANAGER", result.get("status"));
            assertEquals("直属上级审批", result.get("currentStepLabel"));
            assertEquals("刘建国", result.get("directApproverName"));
            assertEquals("李明", result.get("deptApproverName"));
            assertEquals("陈静", result.get("financeApproverName"));
            verify(jdbc).update(contains("direct_approver_employee_id"), any(Object[].class));
            verify(audit).logStrict(eq("PAYROLL_CREATE"), eq("fin.payroll_adjustment"), eq(66L),
                    contains("status=PENDING_DIRECT_MANAGER"));
        }
    }

    @Test
    @DisplayName("创建调整单：跳过本人并去重，链只剩部门主管时初始状态为 PENDING_DEPT_MANAGER")
    void createAdjustmentSkipsSelfAndDuplicate() {
        JdbcTemplate jdbc = jdbc();
        PayrollWorkflowService service = new PayrollWorkflowService(jdbc, mock(AuditLogService.class),
                mock(FinExpenseService.class));
        // 直属上级=本人；部门负责人=财务经理；财务节点与部门负责人重复被去重
        Map<String, Object> employee = map("id", 8L, "name", "张磊", "user_id", 8L, "status", "ACTIVE",
                "manager_id", 8L, "department_id", 2L);
        Map<Long, Map<String, Object>> candidates = Map.of(
                1L, map("id", 1L, "name", "陈静", "user_id", 20L));
        stubCreateQueries(jdbc, employee, map("id", 1L, "name", "陈静", "user_id", 20L),
                candidates, map("id", 1L, "name", "陈静", "user_id", 20L, "status", "ACTIVE"));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("employeeId", 8);
        body.put("periodMonth", "2026-12");
        body.put("adjustmentType", "SALARY");
        body.put("amount", 100);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            Map<String, Object> result = service.createAdjustment(body);
            assertEquals("PENDING_DEPT_MANAGER", result.get("status"));
            assertEquals(null, result.get("directApproverName"));
            assertEquals("陈静", result.get("deptApproverName"));
            assertEquals(null, result.get("financeApproverName"));
        }
    }

    @Test
    @DisplayName("创建调整单：所有节点均不可用时阻断（422）")
    void createAdjustmentBlocksWhenNoApproverAvailable() {
        JdbcTemplate jdbc = jdbc();
        PayrollWorkflowService service = new PayrollWorkflowService(jdbc, mock(AuditLogService.class),
                mock(FinExpenseService.class));
        Map<String, Object> employee = map("id", 8L, "name", "张磊", "user_id", 8L, "status", "ACTIVE",
                "manager_id", null, "department_id", null);
        stubCreateQueries(jdbc, employee, null, Map.of(), null);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("employeeId", 8);
        body.put("periodMonth", "2026-12");
        body.put("adjustmentType", "SALARY");
        body.put("amount", 100);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service.createAdjustment(body));
            assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, ex.getStatusCode());
            verify(jdbc, never()).update(contains("INSERT INTO fin.payroll_adjustment"), any(Object[].class));
        }
    }

    private void stubAdjustment(JdbcTemplate jdbc, Map<String, Object> adjustment,
                                Map<String, Object> actorEmployee, Map<String, Object> financeEmployee) {
        when(jdbc.queryForList(contains("FROM fin.payroll_adjustment WHERE id = ?"), any(Object[].class)))
                .thenReturn(adjustment == null ? List.of() : List.of(adjustment));
        when(jdbc.queryForList(contains("WHERE user_id = ? AND COALESCE("), any(Object[].class)))
                .thenReturn(actorEmployee == null ? List.of() : List.of(actorEmployee));
        when(jdbc.queryForList(contains("WHERE employee_no = ?"), any(Object[].class)))
                .thenReturn(financeEmployee == null ? List.of() : List.of(financeEmployee));
    }

    @Test
    @DisplayName("直属上级节点：非预期审批人 403；预期审批人通过后推进到部门主管")
    void directApproveEnforcesExpectedApproverAndAdvances() {
        JdbcTemplate jdbc = jdbc();
        AuditLogService audit = mock(AuditLogService.class);
        PayrollWorkflowService service = new PayrollWorkflowService(jdbc, audit, mock(FinExpenseService.class));
        Map<String, Object> row = map("id", 1L, "employee_id", 8L, "status", "PENDING_DIRECT_MANAGER",
                "direct_approver_employee_id", 9L, "dept_approver_employee_id", 3L);
        stubAdjustment(jdbc, row, map("id", 12L), null);
        CurrentActor.Actor other = new CurrentActor.Actor(32L, "xiaoa", "小A", "MEMBER");
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(other);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service.directApproveAdjustment(1L));
            assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
            verify(jdbc, never()).update(contains("UPDATE fin.payroll_adjustment"), any(Object[].class));
        }
        stubAdjustment(jdbc, row, map("id", 9L), null);
        CurrentActor.Actor manager = new CurrentActor.Actor(22L, "liu", "刘建国", "MANAGEMENT");
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(manager);
            Map<String, Object> result = service.directApproveAdjustment(1L);
            assertEquals("PENDING_DEPT_MANAGER", result.get("status"));
            assertEquals("刘建国", result.get("directApprovedBy"));
            verify(audit).logStrict(eq("PAYROLL_DIRECT_APPROVE"), eq("fin.payroll_adjustment"), eq(1L),
                    contains("after=status=PENDING_DEPT_MANAGER"));
        }
    }

    @Test
    @DisplayName("部门主管节点通过：有可用财务节点时推进 PENDING_FINANCE；管理员兜底写入审计")
    void deptApproveAdvancesToFinanceWithAdminFallbackAudit() {
        JdbcTemplate jdbc = jdbc();
        AuditLogService audit = mock(AuditLogService.class);
        PayrollWorkflowService service = new PayrollWorkflowService(jdbc, audit, mock(FinExpenseService.class));
        Map<String, Object> row = map("id", 1L, "employee_id", 8L, "status", "PENDING_DEPT_MANAGER",
                "direct_approver_employee_id", 9L, "dept_approver_employee_id", 3L,
                "direct_approved_by", "刘建国");
        stubAdjustment(jdbc, row, null, map("id", 1L, "name", "陈静", "user_id", 20L, "status", "ACTIVE"));
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(admin);
            Map<String, Object> result = service.deptApproveAdjustment(1L);
            assertEquals("PENDING_FINANCE", result.get("status"));
            assertEquals(true, result.get("adminFallback"));
            verify(audit).logStrict(eq("PAYROLL_DEPT_APPROVE"), eq("fin.payroll_adjustment"), eq(1L),
                    contains("管理员兜底"));
        }
    }

    @Test
    @DisplayName("驳回：直属上级节点写 REJECTED 与原因；财务/管理层不能越级审批新链节点")
    void rejectAndNoStageBypass() {
        JdbcTemplate jdbc = jdbc();
        AuditLogService audit = mock(AuditLogService.class);
        PayrollWorkflowService service = new PayrollWorkflowService(jdbc, audit, mock(FinExpenseService.class));
        Map<String, Object> row = map("id", 1L, "employee_id", 8L, "status", "PENDING_DIRECT_MANAGER",
                "direct_approver_employee_id", 9L, "dept_approver_employee_id", 3L);
        stubAdjustment(jdbc, row, map("id", 9L), null);
        CurrentActor.Actor manager = new CurrentActor.Actor(22L, "liu", "刘建国", "MANAGEMENT");
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(manager);
            Map<String, Object> result = service.directRejectAdjustment(1L, "金额有误");
            assertEquals("REJECTED", result.get("status"));
            assertEquals("金额有误", result.get("rejectReason"));
            verify(audit).logStrict(eq("PAYROLL_DIRECT_REJECT"), eq("fin.payroll_adjustment"), eq(1L),
                    contains("金额有误"));
        }
        // 财务不能越过直属/部门节点直接审批
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service.financeApproveAdjustment(1L));
            assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        }
        // 旧管理层接口只接受 PENDING_MANAGEMENT
        when(jdbc.update(contains("management_approved_by"), any(Object[].class))).thenReturn(0);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(admin);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service.managementApproveAdjustment(1L));
            assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        }
    }

    @Test
    @DisplayName("404：调整单不存在")
    void missingAdjustmentReturns404() {
        JdbcTemplate jdbc = jdbc();
        PayrollWorkflowService service = new PayrollWorkflowService(jdbc, mock(AuditLogService.class),
                mock(FinExpenseService.class));
        stubAdjustment(jdbc, null, null, null);
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(admin);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service.directApproveAdjustment(999L));
            assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
        }
    }

    @Test
    @DisplayName("支付日历：每月 4 日审核、5 日全公司发放，演示模式不强制日期")
    void paymentScheduleIsFixedMonthly() {
        JdbcTemplate jdbc = jdbc();
        PayrollWorkflowService service = new PayrollWorkflowService(jdbc, mock(AuditLogService.class),
                mock(FinExpenseService.class));
        Map<String, Object> schedule = service.paymentSchedule("2026-12");
        assertEquals("2026-12", schedule.get("month"));
        assertEquals("2026-12-04", schedule.get("reviewDate"));
        assertEquals("2026-12-05", schedule.get("payDate"));
        assertEquals(true, schedule.get("companyWide"));
        assertEquals(false, schedule.get("demoMode"));
        assertEquals(true, schedule.get("receiptRequired"));
    }
}
