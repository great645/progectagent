package com.jiangwei.platform.oa;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.finance.PayrollWorkflowService;
import com.jiangwei.platform.org.ApprovalRouteService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("OA 晋升申请按目标岗位/职级动态生成审批链")
class OaPromotionChainTest {

    private Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }

    @Test
    @DisplayName("create PROMOTION 传目标岗位/职级给 ApprovalRouteService，并写入含虚拟股东会的步骤")
    void createPromotionPassesTargetToRouteAndWritesSteps() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        AuditLogService audit = mock(AuditLogService.class);
        ApprovalRouteService routeService = mock(ApprovalRouteService.class);
        PayrollWorkflowService payroll = mock(PayrollWorkflowService.class);
        OaRequestService service = new OaRequestService(jdbc, audit, routeService, payroll);

        Map<String, Object> employee = map("id", 12L, "name", "小A", "department_id", 6L,
                "status", "ACTIVE", "position_id", 1L, "job_level", "P5", "manager_id", 11L, "user_id", 32L);
        Map<String, Object> position = map("id", 6L, "code", "P-SALES-MGR", "name", "大区经理",
                "job_level", "P6", "status", "ACTIVE");
        List<Map<String, Object>> route = List.of(
                map("approverId", 11L, "approverName", "张明", "userId", 31L, "stepType", "MANAGER",
                        "stepLabel", "直属上级"),
                map("approverId", null, "approverName", "股东会", "userId", null, "stepType", "SHAREHOLDER",
                        "stepLabel", "股东会决议", "virtual", true));
        when(routeService.resolve("PROMOTION", 12L, "P6", 6L)).thenReturn(route);

        when(jdbc.queryForList(contains("WHERE user_id = ?"), any(Object[].class))).thenReturn(List.of(employee));
        when(jdbc.queryForList(contains("FROM org.position WHERE id = ?"), any(Object[].class)))
                .thenReturn(List.of(position));
        when(jdbc.queryForList(contains("SELECT id, status FROM org.employee WHERE id = ?"), any(Object[].class)))
                .thenReturn(List.of(map("id", 11L, "status", "ACTIVE")));
        when(jdbc.queryForList(contains("SELECT code FROM public.md_department WHERE id = ?"),
                eq(String.class), any(Object[].class)))
                .thenReturn(List.of("IT"));
        when(jdbc.queryForObject(contains("nextval('oa.request_no_seq')"), eq(Long.class))).thenReturn(100000L);
        when(jdbc.queryForObject(contains("INSERT INTO oa.request"), eq(Long.class), any(Object[].class)))
                .thenReturn(55L);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);

        Map<String, Object> body = map("requestType", "PROMOTION", "title", "晋升大区经理",
                "content", "表现优秀", "targetPositionId", 6, "targetJobLevel", "P6");
        try (MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            stp.when(StpUtil::getLoginIdAsLong).thenReturn(32L);
            Map<String, Object> result = service.create(body);
            assertEquals(55L, result.get("id"));
            assertEquals("PENDING", result.get("status"));
            assertEquals(2, result.get("steps"));
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> returnedRoute = (List<Map<String, Object>>) result.get("route");
            assertEquals(2, returnedRoute.size());
            assertEquals(null, returnedRoute.get(1).get("approverId"));
            assertEquals("股东会", returnedRoute.get(1).get("approverName"));
        }
        verify(routeService).resolve("PROMOTION", 12L, "P6", 6L);
        verify(jdbc, times(2)).update(contains("INSERT INTO oa.request_step"), any(Object[].class));
    }
}
