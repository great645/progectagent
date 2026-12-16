package com.jiangwei.platform.finance;

import com.jiangwei.platform.audit.AuditLogService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("FinanceService.overview v2：保留既有字段并挂载责任中心/AR/AP/工资/ToB汇总")
class FinanceServiceOverviewWiringTest {

    private static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }

    @Test
    void overviewKeepsLegacyFieldsAndAddsV2Aggregates() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PnlService pnl = mock(PnlService.class);
        AuditLogService audit = mock(AuditLogService.class);
        FinanceOverviewService overviewService = mock(FinanceOverviewService.class);

        Map<String, Object> pnlMap = new LinkedHashMap<>();
        pnlMap.put("revenue", bd("800"));
        pnlMap.put("cogs", bd("500"));
        pnlMap.put("grossProfit", bd("300"));
        pnlMap.put("grossMargin", bd("37.50"));
        pnlMap.put("expenseTotal", bd("200"));
        pnlMap.put("salaryCost", bd("120"));
        pnlMap.put("bonusCost", bd("30"));
        pnlMap.put("rndCost", bd("20"));
        pnlMap.put("incomeTax", bd("10"));
        pnlMap.put("otherExpense", bd("20"));
        pnlMap.put("approvedExpenseTotal", bd("200"));
        pnlMap.put("pendingExpenseTotal", bd("15"));
        pnlMap.put("pendingExpenseCount", 1L);
        pnlMap.put("creditNoteTotal", BigDecimal.ZERO);
        pnlMap.put("profitBeforeTax", bd("100"));
        pnlMap.put("netProfit", bd("90"));
        pnlMap.put("netProfitWithRnd", bd("90"));
        pnlMap.put("netProfitWithoutRnd", bd("110"));
        when(pnl.monthly("2026-11")).thenReturn(pnlMap);

        Map<String, Object> invoice = new LinkedHashMap<>();
        invoice.put("revenue", bd("800"));
        invoice.put("cost", bd("500"));
        invoice.put("collected", bd("600"));
        invoice.put("receivable", bd("200"));
        invoice.put("invoice_count", 5L);
        when(jdbc.queryForMap(contains("AS invoice_count"), eq("2026-11"))).thenReturn(invoice);
        when(jdbc.queryForObject(contains("due_date < CURRENT_DATE AND amount > paid_amount"),
                eq(BigDecimal.class))).thenReturn(bd("40"));
        when(jdbc.queryForObject(argThat(sql -> sql != null
                        && sql.strip().equals("SELECT COUNT(*) FROM public.fin_invoice")),
                eq(Long.class))).thenReturn(4L);
        when(jdbc.queryForObject(contains("WHERE outbound_delivery_id IS NOT NULL"),
                eq(Long.class))).thenReturn(2L);

        List<Map<String, Object>> centers = List.of(map("code", "CC-FIN"), map("code", "UNASSIGNED"));
        Map<String, Object> profitSummary = map("centerType", "PROFIT_CENTER", "centerCount", 3);
        Map<String, Object> costSummary = map("centerType", "COST_CENTER", "centerCount", 1);
        Map<String, Object> unassigned = map("code", "UNASSIGNED");
        List<String> notes = List.of("note-1", "note-2");
        when(overviewService.centerReport("2026-11"))
                .thenReturn(new FinanceOverviewService.CenterReport(centers, profitSummary, costSummary,
                        unassigned, notes));
        Map<String, Object> arSummary = map("total", bd("1000"));
        Map<String, Object> apSummary = map("unpaid", bd("900"));
        Map<String, Object> payrollSummary = map("adjustmentCount", 4L);
        Map<String, Object> tobPerformance = map("month", "2026-11");
        when(overviewService.arSummary("2026-11")).thenReturn(arSummary);
        when(overviewService.apSummary()).thenReturn(apSummary);
        when(overviewService.payrollSummary("2026-11")).thenReturn(payrollSummary);
        when(overviewService.tobPerformance("2026-11")).thenReturn(tobPerformance);

        FinanceService service = new FinanceService(jdbc, pnl, audit, overviewService);
        Map<String, Object> result = service.overview("2026-11");

        // 既有字段保持不变
        assertEquals("2026-11", result.get("month"));
        assertEquals(false, result.get("demoFallback"));
        assertEquals(bd("800"), result.get("revenue"));
        assertEquals(bd("500"), result.get("cost"));
        assertEquals(bd("300"), result.get("grossProfit"));
        assertEquals(bd("200"), result.get("expenseTotal"));
        assertEquals(bd("90"), result.get("netProfit"));
        assertEquals(bd("200"), result.get("receivable"));
        assertEquals(bd("40"), result.get("overdue"));
        assertEquals(bd("600"), result.get("collected"));
        assertEquals(5L, result.get("invoiceCount"));
        assertEquals(bd("0"), result.get("budgetAmount"));
        assertNull(result.get("budgetExecution"));
        assertEquals(2L, result.get("batchLinkedCount"));
        assertEquals(4L, result.get("invoiceTotal"));
        assertEquals(bd("50.00"), result.get("batchCoverage"));
        assertTrue(result.get("creditNotes") instanceof List<?>);
        assertTrue(result.get("budgetExecutions") instanceof List<?>);
        assertTrue(result.get("invoices") instanceof List<?>);
        assertTrue(result.get("paymentPlans") instanceof List<?>);
        assertTrue(result.get("apPayables") instanceof List<?>);

        // v2 新增字段
        assertSame(centers, result.get("byResponsibilityCenter"));
        assertSame(profitSummary, result.get("profitCenterSummary"));
        assertSame(costSummary, result.get("costCenterSummary"));
        assertSame(unassigned, result.get("responsibilityCenterUnassigned"));
        assertSame(notes, result.get("responsibilityCenterNotes"));
        assertSame(arSummary, result.get("arSummary"));
        assertSame(apSummary, result.get("apSummary"));
        assertSame(payrollSummary, result.get("payrollSummary"));
        assertSame(tobPerformance, result.get("tobPerformance"));
    }

    @Test
    void tobPerformanceDelegatesWithResolvedMonth() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        FinanceOverviewService overviewService = mock(FinanceOverviewService.class);
        Map<String, Object> fixture = map("month", "2026-11", "summary", map("salesAmount", bd("1")));
        when(overviewService.tobPerformance("2026-11")).thenReturn(fixture);
        FinanceService service = new FinanceService(jdbc, mock(PnlService.class),
                mock(AuditLogService.class), overviewService);

        assertSame(fixture, service.tobPerformance("2026-11"));
    }
}
