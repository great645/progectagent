package com.jiangwei.platform.finance;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("审批中心与 OA 关联：排除重复 OA 通用行、展示回写结果")
class ApprovalCenterOaLinkTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @InjectMocks
    private ApprovalCenterService service;

    @Test
    @DisplayName("审批中心 OA 行返回 writeback，且通用审批查询排除 OA 类型")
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

        when(jdbcTemplate.queryForList(anyString()))
                .thenReturn(List.of())
                .thenReturn(List.of())
                .thenReturn(List.of())
                .thenReturn(List.of())
                .thenReturn(List.of())
                .thenReturn(List.of(oaRow));

        List<Map<String, Object>> rows = service.allForRole("ADMIN");
        assertEquals(1, rows.size());
        Map<String, Object> row = rows.get(0);
        assertEquals("OA", row.get("source"));
        assertEquals("EMPLOYEE_PROMOTION", row.get("writebackType"));
        assertEquals(77L, row.get("writebackRefId"));
        assertEquals("APPLIED", row.get("writebackStatus"));
        assertEquals("岗位 1→7，职级 P5→P6", row.get("writebackDetail"));

        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate, times(6)).queryForList(sql.capture());
        assertTrue(sql.getAllValues().stream().anyMatch(s ->
                s.contains("NOT IN ('OA', 'OA_REQUEST')")));
    }
}
