package com.jiangwei.platform.finance;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PnlServiceTest {

    @Test
    void approvedExpensesOnlyAndPendingShownSeparately() {
        Map<String, Object> invoice = new LinkedHashMap<>();
        invoice.put("revenue", new BigDecimal("1000000"));
        invoice.put("cogs", new BigDecimal("400000"));
        invoice.put("invoice_tax", new BigDecimal("130000"));
        invoice.put("invoice_count", 10L);
        List<Map<String, Object>> approved = List.of(
                row("SALARY", "100000"),
                row("BONUS", "20000"),
                row("RND", "50000"),
                row("INCOME_TAX", "30000"),
                row("TRAVEL", "40000"));
        Map<String, Object> pnl = PnlService.build(invoice, approved, new BigDecimal("99999"), 2);
        assertEquals(new BigDecimal("100000"), pnl.get("salaryCost"));
        assertEquals(new BigDecimal("20000"), pnl.get("bonusCost"));
        assertEquals(new BigDecimal("50000"), pnl.get("rndCost"));
        assertEquals(new BigDecimal("30000"), pnl.get("incomeTax"));
        // 非固定科目归入 OTHER
        assertEquals(new BigDecimal("40000"), pnl.get("otherExpense"));
        assertEquals(new BigDecimal("240000"), pnl.get("expenseTotal"));
        assertEquals(new BigDecimal("390000"), pnl.get("profitBeforeTax"));
        assertEquals(new BigDecimal("360000"), pnl.get("netProfitWithRnd"));
        assertEquals(new BigDecimal("410000"), pnl.get("netProfitWithoutRnd"));
        assertEquals(new BigDecimal("360000"), pnl.get("netProfit"));
        // PENDING 费用不进入损益，单独列示
        assertEquals(new BigDecimal("99999"), pnl.get("pendingExpenseTotal"));
        assertEquals(2L, pnl.get("pendingExpenseCount"));
        assertEquals(new BigDecimal("600000"), pnl.get("grossProfit"));
        assertEquals(new BigDecimal("60.00"), pnl.get("grossMargin"));
    }

    @Test
    void emptyExpensesGiveZeroProfitNotError() {
        Map<String, Object> invoice = new LinkedHashMap<>();
        invoice.put("revenue", new BigDecimal("1000"));
        invoice.put("cogs", new BigDecimal("400"));
        invoice.put("invoice_tax", BigDecimal.ZERO);
        invoice.put("invoice_count", 1L);
        Map<String, Object> pnl = PnlService.build(invoice, List.of(), BigDecimal.ZERO, 0);
        assertEquals(new BigDecimal("600"), pnl.get("profitBeforeTax"));
        assertEquals(new BigDecimal("0"), pnl.get("expenseTotal"));
        assertEquals(new BigDecimal("0"), pnl.get("pendingExpenseTotal"));
    }

    @Test
    void creditNotesReduceRevenueGrossProfitAndNetProfit() {
        Map<String, Object> invoice = new LinkedHashMap<>();
        invoice.put("revenue", new BigDecimal("1000"));
        invoice.put("cogs", new BigDecimal("400"));
        invoice.put("invoice_tax", BigDecimal.ZERO);
        invoice.put("invoice_count", 1L);
        Map<String, Object> pnl = PnlService.build(invoice, List.of(), BigDecimal.ZERO, 0);
        PnlService.applyCreditNotes(pnl, new BigDecimal("100"));
        assertEquals(new BigDecimal("900"), pnl.get("revenue"));
        assertEquals(new BigDecimal("500"), pnl.get("grossProfit"));
        assertEquals(new BigDecimal("55.56"), pnl.get("grossMargin"));
        assertEquals(new BigDecimal("500"), pnl.get("profitBeforeTax"));
        assertEquals(new BigDecimal("500"), pnl.get("netProfitWithRnd"));
        assertEquals(new BigDecimal("500"), pnl.get("netProfit"));
        assertEquals(new BigDecimal("100"), pnl.get("creditNoteTotal"));
    }

    private Map<String, Object> row(String category, String amount) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("category", category);
        m.put("amount", new BigDecimal(amount));
        return m;
    }
}
