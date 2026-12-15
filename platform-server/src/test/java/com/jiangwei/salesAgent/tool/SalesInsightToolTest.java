package com.jiangwei.salesAgent.tool;

import com.jiangwei.salesAgent.security.UserContext;
import com.jiangwei.salesAgent.service.SalesInsightService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SalesInsightToolTest {

    @Mock
    private SalesInsightService insightService;

    private SalesInsightTool tool() {
        return new SalesInsightTool(insightService);
    }

    @AfterEach
    void clear() {
        UserContext.clear();
    }

    @Test
    @DisplayName("工具范围：非销售/未知角色拒绝，不调用查询服务")
    void nonSalesRoleDenied() {
        UserContext.set(new UserContext.UserInfo(1L, "member", "MEMBER", 1L, null));
        String result = tool().queryMetrics("2026-11-01", "2026-11-30", null, null, null);
        assertTrue(result.contains("无权"));
        verifyNoInteractions(insightService);
    }

    @Test
    @DisplayName("工具范围：销售专员缺少 repId 失败关闭")
    void salesRepMissingRepIdDenied() {
        UserContext.set(new UserContext.UserInfo(2L, "rep", "SALES_REP", 1L, null));
        String result = tool().rankSales("REGION", "SALES", "2026-11-01", "2026-11-30", null, 5);
        assertTrue(result.contains("无权"));
        verifyNoInteractions(insightService);
    }

    @Test
    @DisplayName("工具参数校验：非法日期/维度/metric 直接返回参数错误")
    void invalidArgumentsRejected() {
        UserContext.set(new UserContext.UserInfo(3L, "dir", "SALES_DIRECTOR", null, null));
        assertTrue(tool().queryMetrics("2026/11/01", "2026-11-30", null, null, null)
                .contains("参数错误"));
        assertTrue(tool().rankSales("BAD_DIM", "SALES", "2026-11-01", "2026-11-30", null, 5)
                .contains("参数错误"));
        assertTrue(tool().rankSales("REGION", "BAD_METRIC", "2026-11-01", "2026-11-30", null, 5)
                .contains("参数错误"));
        assertTrue(tool().generateSalesChart("BAD", "REGION", "SALES", "2026-11-01", "2026-11-30", null, null)
                .contains("参数错误"));
        verifyNoInteractions(insightService);
    }

    @Test
    @DisplayName("工具范围：经理传他区 regionName 会被忽略，由查询层按本区过滤")
    void managerRegionNameIsIgnored() {
        UserContext.set(new UserContext.UserInfo(4L, "mgr", "SALES_MANAGER", 1L, null));
        when(insightService.compareMetrics(any(), any(), any(), any(), any()))
                .thenReturn(new SalesInsightService.Comparison(
                        new SalesInsightService.Metrics(java.math.BigDecimal.ZERO, 0,
                                java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO,
                                java.math.BigDecimal.ZERO, null, null),
                        new SalesInsightService.Metrics(java.math.BigDecimal.ZERO, 0,
                                java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO,
                                java.math.BigDecimal.ZERO, null, null),
                        java.math.BigDecimal.ZERO, java.math.BigDecimal.ZERO));

        tool().queryMetrics("2026-11-01", "2026-11-30", "华南区", null, 99L);

        verify(insightService).compareMetrics(eq(LocalDate.parse("2026-11-01")),
                eq(LocalDate.parse("2026-11-30")), isNull(), isNull(), isNull());
    }
}
