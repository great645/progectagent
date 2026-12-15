package com.jiangwei.platform.masterdata;

import com.jiangwei.salesAgent.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class TerminalReportToolTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    @AfterEach
    void clear() {
        UserContext.clear();
    }

    @Test
    @DisplayName("终端工具：销售专员/经理无权访问全量终端数据")
    void salesRepDenied() {
        UserContext.set(new UserContext.UserInfo(1L, "rep", "SALES_REP", 1L, 1L));
        String result = new TerminalReportTool(jdbcTemplate).queryTerminalRanking(5, "202611");
        assertTrue(result.contains("无权"));
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    @DisplayName("终端工具：非法批次格式在查询前拒绝")
    void invalidBatchRejected() {
        UserContext.set(new UserContext.UserInfo(2L, "admin", "ADMIN", null, null));
        String result = new TerminalReportTool(jdbcTemplate).queryWarningSummary("2026-11");
        assertTrue(result.contains("参数错误"));
        verifyNoInteractions(jdbcTemplate);
    }
}
