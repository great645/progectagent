package com.jiangwei.platform.masterdata;

import com.jiangwei.salesAgent.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
@Slf4j
public class TerminalReportTool {

    private final JdbcTemplate jdbcTemplate;
    private static final java.util.Set<String> ALLOWED_ROLES = java.util.Set.of(
            "ADMIN", "MANAGEMENT", "FINANCE", "SUPPLY_CHAIN", "SALES_DIRECTOR");

    @Tool(description = """
            诊断某条终端客户异常预警：根据终端、产品、当月数量、历史月均、倍数、扫码和触发指标，
            输出现象、证据、风险和处置建议。适用于“这条预警为什么触发/怎么处理”等问题。
            """)
    public String diagnoseTerminalWarning(
            @ToolParam(description = "终端客户名称，如 中华人康医药·华东一区") String terminal) {
        String denied = denyReason();
        if (denied != null) return denied;
        if (terminal == null || terminal.isBlank()) return "参数错误：终端客户名称不能为空。";
        if (terminal.length() > 200) return "参数错误：终端客户名称过长。";
        try {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                    SELECT * FROM public.terminal_warning_record
                    WHERE terminal = ? ORDER BY batch_ym DESC LIMIT 1
                    """, terminal.trim());
            if (rows.isEmpty()) return "未找到该终端的预警记录：" + terminal;
            Map<String, Object> r = rows.get(0);
            return "【终端预警诊断】" + r.get("terminal") + " · " + r.get("product") + "\n" +
                    "- 风险等级：" + r.get("level") + "\n" +
                    "- 当月数量：" + r.get("cur_qty") + "\n" +
                    "- 2025月均：" + r.get("y25_avg") + "，倍数：" + r.get("r25") + "\n" +
                    "- 2026月均：" + r.get("y26_avg") + "，倍数：" + r.get("r26") + "\n" +
                    "- 扫码月均：" + r.get("scan_avg") + "，倍数：" + r.get("rs") + "\n" +
                    "- 触发指标：" + r.get("trigger") + "\n" +
                    "建议：优先核查上游客户实际销售去向、终端收货真实性和客户映射关系。";
        } catch (Exception e) {
            log.warn("diagnoseTerminalWarning 失败", e);
            return "终端预警诊断失败，请稍后重试。";
        }
    }

    @Tool(description = """
            查询终端客户异常预警摘要：当前批次异常数、预警数、高风险/中风险/低风险数量。
            适用于终端预警、异常数量、风险等级等问题。
            """)
    public String queryWarningSummary(
            @ToolParam(description = "批次，格式 YYYYMM，如 202611；不传则取最新批次", required = false) String batchYm) {
        String denied = denyReason();
        if (denied != null) return denied;
        if (!validBatch(batchYm)) return "参数错误：批次格式应为 YYYYMM。";
        try {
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
        } catch (Exception e) {
            log.warn("queryWarningSummary 失败", e);
            return "终端预警摘要查询失败，请稍后重试。";
        }
    }

    @Tool(description = """
            查询终端机构排名（按 2026 YTD 累计降序）。返回排名、终端、类型、省份、2026 累计、2025 同期、同比。
            适用于终端排名、Top 终端、医院/经销商对比等问题。
            """)
    public String queryTerminalRanking(
            @ToolParam(description = "返回前 N 名，默认 5，最大 20", required = false) Integer topN,
            @ToolParam(description = "批次 YYYYMM；不传则取最新", required = false) String batchYm) {
        String denied = denyReason();
        if (denied != null) return denied;
        if (!validBatch(batchYm)) return "参数错误：批次格式应为 YYYYMM。";
        try {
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
        } catch (Exception e) {
            log.warn("queryTerminalRanking 失败", e);
            return "终端排名查询失败，请稍后重试。";
        }
    }

    @Tool(description = """
            查询 SKU Top200 排名（按 2026 YTD 累计降序）。返回排名、SKU、品类、2026 累计、2025 同期、同比、覆盖终端数。
            适用于 SKU 排名、产品贡献、品类对比等问题。
            """)
    public String querySkuRanking(
            @ToolParam(description = "返回前 N 名，默认 5，最大 20", required = false) Integer topN,
            @ToolParam(description = "批次 YYYYMM；不传则取最新", required = false) String batchYm) {
        String denied = denyReason();
        if (denied != null) return denied;
        if (!validBatch(batchYm)) return "参数错误：批次格式应为 YYYYMM。";
        try {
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
        } catch (Exception e) {
            log.warn("querySkuRanking 失败", e);
            return "SKU 排名查询失败，请稍后重试。";
        }
    }

    private String batch(String batchYm) {
        if (batchYm != null && !batchYm.isBlank()) return batchYm.trim();
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT batch_ym FROM public.terminal_warning_record ORDER BY batch_ym DESC LIMIT 1", String.class);
        return rows.isEmpty() ? "202611" : rows.get(0);
    }

    private boolean validBatch(String batchYm) {
        return batchYm == null || batchYm.isBlank() || batchYm.trim().matches("^\\d{6}$");
    }

    private String denyReason() {
        UserContext.UserInfo p = UserContext.get();
        if (p == null || p.userId() == null || p.role() == null || !ALLOWED_ROLES.contains(p.role())) {
            return "无权查看终端预警/排名数据：仅管理层、管理员、财务、供应链或销售总监可访问全量终端数据。";
        }
        return null;
    }
}
