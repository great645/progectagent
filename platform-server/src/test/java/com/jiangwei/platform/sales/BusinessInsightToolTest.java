package com.jiangwei.platform.sales;

import com.jiangwei.platform.finance.FinanceService;
import com.jiangwei.platform.org.OrgService;
import com.jiangwei.platform.salesperformance.SalesPerformanceService;
import com.jiangwei.platform.supplychain.SupplyChainService;
import com.jiangwei.salesAgent.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class BusinessInsightToolTest {

    @Mock private FinanceService financeService;
    @Mock private SalesPerformanceService salesPerformanceService;
    @Mock private SupplyChainService supplyChainService;
    @Mock private OrgService orgService;

    private BusinessInsightTool tool() {
        return new BusinessInsightTool(financeService, salesPerformanceService,
                supplyChainService, orgService);
    }

    @AfterEach
    void clear() {
        UserContext.clear();
    }

    @Test
    @DisplayName("财务工具：非财务角色明确拒绝")
    void financeDeniedForSalesRep() {
        UserContext.set(new UserContext.UserInfo(1L, "rep", "SALES_REP", 1L, 1L));
        String result = tool().queryFinanceSummary("2026-11");
        assertTrue(result.contains("无权"));
        verifyNoInteractions(financeService);
    }

    @Test
    @DisplayName("财务工具：非法月份参数不调用服务")
    void financeInvalidMonthRejected() {
        UserContext.set(new UserContext.UserInfo(2L, "fin", "FINANCE", null, null));
        String result = tool().queryFinanceSummary("2026-13");
        assertTrue(result.contains("参数错误"));
        verifyNoInteractions(financeService);
    }

    @Test
    @DisplayName("销售绩效工具：销售专员缺少 repId 时拒绝，避免查询全量")
    void salesPerformanceMissingRepIdFailClosed() {
        UserContext.set(new UserContext.UserInfo(3L, "rep", "SALES_REP", 1L, null));
        String result = tool().querySalesPerformance("2026-11");
        assertTrue(result.contains("无权"));
        verifyNoInteractions(salesPerformanceService);
    }

    @Test
    @DisplayName("销售绩效工具：区域经理按本大区范围调用服务")
    void salesPerformanceUsesManagerScope() {
        UserContext.set(new UserContext.UserInfo(4L, "mgr", "SALES_MANAGER", 1L, null));
        when(salesPerformanceService.overview("2026-11", "SALES_MANAGER", null, 1L))
                .thenReturn(Map.of("month", "2026-11", "summary", Map.of("repCount", 1)));
        String result = tool().querySalesPerformance("2026-11");
        assertTrue(result.contains("销售绩效"));
        verify(salesPerformanceService).overview("2026-11", "SALES_MANAGER", null, 1L);
        verifyNoMoreInteractions(salesPerformanceService);
    }
}
