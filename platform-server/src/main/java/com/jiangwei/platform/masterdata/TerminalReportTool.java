package com.jiangwei.platform.masterdata;

import lombok.RequiredArgsConstructor;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

/**
 * 终端客户异常预警工具：数据来自 V9 的预警结果表/排名表。
 * 页面当前使用脱敏静态报告，工具为后续接入真实报告数据预留同一份 schema。
 */
@org.springframework.stereotype.Component
@RequiredArgsConstructor
public class TerminalReportTool {

    private final JdbcTemplate jdbcTemplate;

    @Tool(description = """
            查询终端客户异常预警摘要：当前批次异常数、预警数、高风险/中风险/低风险数量。
            适用于终端预警、异常数量、风险等级等问题。
            """)
    public String queryWarningSummary(
            @ToolParam(description = "批次，格式 YYYYMM，如 202611；不传则取最新批次", required = false) String batchYm) {
        String batch = batch(batchYm);
        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT COUNT(*) AS total,
                       COUNT(*) FILTER (WHERE level = '高') AS high,
                       COUNT(*) FILTER (WHERE level = '中') AS mid,
                       COUNT(*) FILTER (WHERE level = '低') AS low,
                       COUNT(*) FILTER (WHERE level IN ('高','中')) AS alerted
                FROM public.terminal_warning_record WHERE batch_ym = ?
                """, batch);
        return "【终端客户异常预警】批次 " + batch + "\n" +
                "- 异常总数：" + row.get("total") + "\n" +
                "- 预警数量：" + row.get("alerted") + "\n" +
                "- 高风险：" + row.get("high") + "，中风险：" + row.get("mid") + "，低风险：" + row.get("low") + "\n" +
                "提示：高风险优先处理；反向大额退货固定高风险。";
    }

    @Tool(description = """
            查询终端机构排名（按 2026 YTD 累计降序）。返回排名、终端、类型、省份、2026 累计、2025 同期、同比。
            适用于终端排名、Top 终端、医院/经销商对比等问题。
            """)
    public String queryTerminalRanking(
            @ToolParam(description = "返回前 N 名，默认 5，最大 20", required = false) Integer topN,
            @ToolParam(description = "批次 YYYYMM；不传则取最新", required = false) String batchYm) {
        String batch = batch(batchYm);
        int limit = topN == null ? 5 : Math.max(1, Math.min(topN, 20));
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT rank_no, terminal, cust_type, province, amount2026, amount2025, yoy
                FROM public.terminal_rank WHERE batch_ym = ? ORDER BY rank_no LIMIT ?
                """, batch, limit);
        StringBuilder sb = new StringBuilder("【终端机构排名】" + batch + "\n");
        for (Map<String, Object> r : rows) {
            sb.append(r.get("rank_no")).append(". ").append(r.get("terminal"))
                    .append("（").append(r.get("cust_type")).append(" / ").append(r.get("province")).append("）")
                    .append(" 2026累计 ").append(r.get("amount2026"))
                    .append("，2025同期 ").append(r.get("amount2025"))
                    .append("，同比 ").append(r.get("yoy")).append("%\n");
        }
        return sb.toString();
    }

    @Tool(description = """
            查询 SKU Top200 排名（按 2026 YTD 累计降序）。返回排名、SKU、品类、2026 累计、2025 同期、同比、覆盖终端数。
            适用于 SKU 排名、产品贡献、品类对比等问题。
            """)
    public String querySkuRanking(
            @ToolParam(description = "返回前 N 名，默认 5，最大 20", required = false) Integer topN,
            @ToolParam(description = "批次 YYYYMM；不传则取最新", required = false) String batchYm) {
        String batch = batch(batchYm);
        int limit = topN == null ? 5 : Math.max(1, Math.min(topN, 20));
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT rank_no, product, category, amount2026, amount2025, yoy, terminal_count
                FROM public.sku_rank WHERE batch_ym = ? ORDER BY rank_no LIMIT ?
                """, batch, limit);
        StringBuilder sb = new StringBuilder("【SKU Top200】" + batch + "\n");
        for (Map<String, Object> r : rows) {
            sb.append(r.get("rank_no")).append(". ").append(r.get("product"))
                    .append("（").append(r.get("category")).append("）")
                    .append(" 2026累计 ").append(r.get("amount2026"))
                    .append("，2025同期 ").append(r.get("amount2025"))
                    .append("，同比 ").append(r.get("yoy")).append("%")
                    .append("，覆盖终端 ").append(r.get("terminal_count")).append(" 个\n");
        }
        return sb.toString();
    }

    private String batch(String batchYm) {
        if (batchYm != null && !batchYm.isBlank()) return batchYm.trim();
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT batch_ym FROM public.terminal_warning_record ORDER BY batch_ym DESC LIMIT 1", String.class);
        return rows.isEmpty() ? "202611" : rows.get(0);
    }
}
