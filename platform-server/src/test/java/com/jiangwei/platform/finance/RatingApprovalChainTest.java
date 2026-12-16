package com.jiangwei.platform.finance;

import com.jiangwei.platform.audit.AuditLogService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("绩效评级调整审批链：部门/大区负责人 -> 财务主管，禁止自批")
class RatingApprovalChainTest {

    private Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    private BonusWorkflowService service(JdbcTemplate jdbc, AuditLogService audit) {
        return new BonusWorkflowService(jdbc, audit, mock(BonusCalculator.class),
                mock(PayrollWorkflowService.class), mock(FinExpenseService.class));
    }

    private void stubRatingRow(JdbcTemplate jdbc, Map<String, Object> row) {
        when(jdbc.queryForList(contains("FROM perf.rating_adjustment WHERE id = ?"), any(Object[].class)))
                .thenReturn(row == null ? List.of() : List.of(row));
        if (row != null) {
            when(jdbc.queryForMap(contains("FROM perf.rating_adjustment WHERE id = ?"), eq(1L)))
                    .thenReturn(row);
        }
    }

    private void stubDeptLeader(JdbcTemplate jdbc, Map<String, Object> leader) {
        when(jdbc.queryForList(contains("JOIN org.employee e ON e.id = d.leader_employee_id"),
                any(Object[].class))).thenReturn(leader == null ? List.of() : List.of(leader));
        when(jdbc.queryForList(contains("AND se.role = 'SALES_MANAGER'"), any(Object[].class)))
                .thenReturn(List.of());
    }

    @Test
    @DisplayName("申请人不能审批评级调整（部门节点 409），且不落库")
    void creatorCannotApproveDeptStage() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        stubRatingRow(jdbc, map("id", 1L, "rep_id", 8L, "status", "PENDING_DEPT",
                "created_by", "陈静", "created_by_user_id", 20L));
        CurrentActor.Actor creator = new CurrentActor.Actor(20L, "chenjing", "陈静", "FINANCE");
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(creator);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service(jdbc, mock(AuditLogService.class)).approveRating(1L, "DEPT", "同意"));
            assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
            assertTrue(ex.getReason().contains("不能审批自己"));
            verify(jdbc, never()).update(contains("perf.rating_adjustment"), any(Object[].class));
        }
    }

    @Test
    @DisplayName("申请人不能驳回首己的评级调整（财务节点 409）")
    void creatorCannotRejectFinanceStage() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        stubRatingRow(jdbc, map("id", 1L, "rep_id", 8L, "status", "PENDING_FINANCE",
                "created_by", "陈静", "created_by_user_id", 20L));
        CurrentActor.Actor creator = new CurrentActor.Actor(20L, "chenjing", "陈静", "FINANCE");
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(creator);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service(jdbc, mock(AuditLogService.class)).rejectRating(1L, "原因"));
            assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
            verify(jdbc, never()).update(contains("perf.rating_adjustment"), any(Object[].class));
        }
    }

    @Test
    @DisplayName("部门节点非预期审批人 403；预期部门负责人通过后进入 PENDING_FINANCE")
    void deptApproverMustMatchAndAdvances() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        AuditLogService audit = mock(AuditLogService.class);
        Map<String, Object> row = map("id", 1L, "rep_id", 8L, "status", "PENDING_DEPT",
                "created_by", "陈静", "created_by_user_id", 20L);
        stubRatingRow(jdbc, row);
        stubDeptLeader(jdbc, map("id", 3L, "name", "李明", "user_id", 1L, "status", "ACTIVE"));
        when(jdbc.queryForList(contains("WHERE user_id = ? AND COALESCE("), any(Object[].class)))
                .thenReturn(List.of(map("id", 12L, "name", "小A", "user_id", 32L)));
        CurrentActor.Actor other = new CurrentActor.Actor(32L, "xiaoa", "小A", "SALES_MANAGER");
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(other);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service(jdbc, audit).approveRating(1L, "DEPT", "同意"));
            assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        }
        when(jdbc.queryForList(contains("WHERE user_id = ? AND COALESCE("), any(Object[].class)))
                .thenReturn(List.of(map("id", 3L, "name", "李明", "user_id", 1L)));
        CurrentActor.Actor deptLeader = new CurrentActor.Actor(1L, "liming", "李明", "SALES_MANAGER");
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(deptLeader);
            Map<String, Object> result = service(jdbc, audit).approveRating(1L, "DEPT", "同意");
            assertEquals("PENDING_FINANCE", result.get("status"));
            verify(jdbc).update(contains("dept_approved_by"), any(Object[].class));
            verify(audit).log(eq("RATING_DEPT_APPROVE"), eq("perf.rating_adjustment"), eq(1L),
                    contains("after=status=PENDING_FINANCE"));
        }
    }

    @Test
    @DisplayName("财务节点仅 FINANCE/ADMIN；财务通过后终态 APPROVED")
    void financeApproveTerminal() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        AuditLogService audit = mock(AuditLogService.class);
        stubRatingRow(jdbc, map("id", 1L, "rep_id", 8L, "status", "PENDING_FINANCE",
                "created_by", "其他发起人", "created_by_user_id", 99L));
        CurrentActor.Actor finance = new CurrentActor.Actor(20L, "chenjing", "陈静", "FINANCE");
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(finance);
            Map<String, Object> result = service(jdbc, audit).approveRating(1L, "FINANCE", "同意");
            assertEquals("APPROVED", result.get("status"));
            verify(jdbc).update(contains("finance_approved_by"), any(Object[].class));
            verify(audit).log(eq("RATING_FINANCE_APPROVE"), eq("perf.rating_adjustment"), eq(1L),
                    contains("after=status=APPROVED"));
        }
        // 非财务角色调用财务节点 403
        CurrentActor.Actor manager = new CurrentActor.Actor(1L, "liming", "李明", "SALES_MANAGER");
        try (MockedStatic<CurrentActor> m = Mockito.mockStatic(CurrentActor.class)) {
            m.when(CurrentActor::current).thenReturn(manager);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> service(jdbc, audit).approveRating(1L, "FINANCE", "同意"));
            assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        }
    }

    @Test
    @DisplayName("评级列表返回 createdByName/deptApproverName/financeApproverName/已审批字段与 steps")
    void ratingsExposeFullChain() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        Map<String, Object> row = map("id", 1L, "rep_id", 8L, "period_month", "2026-11-01",
                "old_grade", "B", "new_grade", "A", "reason", "季度表现优秀",
                "status", "PENDING_DEPT", "created_by", "陈静", "created_by_user_id", 20L,
                "created_by_name", "陈静（财务经理）", "created_at", "2026-11-10 09:00:00",
                "dept_approved_by", null, "dept_approved_at", null,
                "finance_approved_by", null, "finance_approved_at", null);
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("FROM perf.rating_adjustment r")) return List.of(row);
            if (sql.contains("JOIN org.employee e ON e.id = d.leader_employee_id")) {
                return List.of(map("id", 3L, "name", "李明", "user_id", 1L, "status", "ACTIVE"));
            }
            if (sql.contains("AND se.role = 'SALES_MANAGER'")) return List.of();
            if (sql.contains("WHERE employee_no = ?")) {
                return List.of(map("id", 1L, "name", "陈静", "user_id", 20L, "status", "ACTIVE"));
            }
            return List.of();
        });
        List<Map<String, Object>> ratings = service(jdbc, mock(AuditLogService.class)).ratings();
        assertEquals(1, ratings.size());
        Map<String, Object> r = ratings.get(0);
        assertEquals("陈静（财务经理）", r.get("createdByName"));
        assertEquals("李明", r.get("deptApproverName"));
        assertEquals("陈静", r.get("financeApproverName"));
        assertTrue(r.containsKey("deptApprovedBy"));
        assertTrue(r.containsKey("deptApprovedAt"));
        assertTrue(r.containsKey("financeApprovedBy"));
        assertTrue(r.containsKey("financeApprovedAt"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> steps = (List<Map<String, Object>>) r.get("steps");
        assertEquals(2, steps.size());
        assertEquals("部门/大区负责人", steps.get(0).get("roleLabel"));
        assertEquals("李明", steps.get(0).get("approverName"));
        assertEquals("PENDING", steps.get(0).get("status"));
        assertEquals(Boolean.TRUE, steps.get(0).get("current"));
        assertEquals("财务主管", steps.get(1).get("roleLabel"));
        assertEquals("陈静", steps.get(1).get("approverName"));
        assertEquals("PENDING", steps.get(1).get("status"));
        assertEquals("审批中", r.get("statusLabel"));
    }
}
