package com.jiangwei.platform.finance;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("审批中心与 OA 关联：排除重复 OA 通用行、展示回写结果与虚拟股东会步骤")
class ApprovalCenterOaLinkTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @InjectMocks
    private ApprovalCenterService service;

    @Test
    @DisplayName("审批中心 OA 行返回 writeback、中文步骤名与虚拟股东会节点，且通用审批查询排除 OA 类型")
    void oaRowsExposeWritebackAndGenericExcludesOa() {
        Map<String, Object> oaRow = new HashMap<>();
        oaRow.put("id", 12L);
        oaRow.put("request_no", "OA-2026-900");
        oaRow.put("request_type", "PROMOTION");
        oaRow.put("title", "晋升申请");
        oaRow.put("applicant", "小A");
        oaRow.put("status", "APPROVED");
        oaRow.put("current_step", 5);
        oaRow.put("total_steps", 5);
        oaRow.put("submitted_at", "2026-12-15 10:00:00");
        oaRow.put("finished_at", "2026-12-15 11:00:00");
        oaRow.put("writeback_type", "EMPLOYEE_PROMOTION");
        oaRow.put("writeback_ref_id", 77L);
        oaRow.put("writeback_status", "APPLIED");
        oaRow.put("writeback_detail", "岗位 1→7，职级 P5→P6");
        oaRow.put("writeback_at", "2026-12-15 11:00:00");
        List<Map<String, Object>> steps = new ArrayList<>();
        steps.add(step(1, "MANAGER", "直属上级", "刘建国", 9L, "APPROVED"));
        steps.add(step(2, "DEPT_HEAD", "部门主管", "张明", 11L, "APPROVED"));
        steps.add(step(3, "MANAGEMENT", "管理层", "刘建国", 9L, "APPROVED"));
        steps.add(step(4, "VP_CEO", "VP/CEO", "刘建国", 9L, "APPROVED"));
        Map<String, Object> shareholder = step(5, "SHAREHOLDER", "股东会", "股东会", null, "APPROVED");
        steps.add(shareholder);

        when(jdbcTemplate.queryForList(anyString())).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if (sql.contains("FROM oa.request r")) return List.of(oaRow);
            if (sql.contains("FROM oa.request_step")) return steps;
            return List.of();
        });
        when(jdbcTemplate.queryForList(anyString(), any(Object[].class))).thenReturn(List.of());

        List<Map<String, Object>> rows = service.allForRole("ADMIN");
        assertEquals(1, rows.size());
        Map<String, Object> row = rows.get(0);
        assertEquals("OA", row.get("source"));
        assertEquals("EMPLOYEE_PROMOTION", row.get("writebackType"));
        assertEquals(77L, row.get("writebackRefId"));
        assertEquals("APPLIED", row.get("writebackStatus"));
        assertEquals("岗位 1→7，职级 P5→P6", row.get("writebackDetail"));
        assertEquals("已通过", row.get("statusLabel"));
        assertFalse((Boolean) row.get("canApprove"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> returnedSteps = (List<Map<String, Object>>) row.get("steps");
        assertEquals(5, returnedSteps.size());
        assertEquals("直属上级", returnedSteps.get(0).get("roleLabel"));
        assertEquals("VP/CEO", returnedSteps.get(3).get("roleLabel"));
        Map<String, Object> last = returnedSteps.get(4);
        assertEquals("股东会决议", last.get("roleLabel"));
        assertEquals("股东会", last.get("approverName"));
        assertEquals("已通过", last.get("statusLabel"));
        assertEquals("APPROVED", last.get("status"));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate, times(10)).queryForList(sql.capture());
        assertTrue(sql.getAllValues().stream().anyMatch(s ->
                s.contains("NOT IN ('OA', 'OA_REQUEST')")));
    }

    private Map<String, Object> step(int stepNo, String role, String approver, String name,
                                     Long approverId, String status) {
        Map<String, Object> s = new HashMap<>();
        s.put("request_id", 12L);
        s.put("step_no", stepNo);
        s.put("step_role", role);
        s.put("approver", name);
        s.put("approver_id", approverId);
        s.put("status", status);
        s.put("decided_at", "2026-12-15 10:30:00");
        s.put("comment", role + " 同意");
        return s;
    }
}
