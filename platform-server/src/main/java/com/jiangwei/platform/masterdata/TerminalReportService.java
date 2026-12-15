package com.jiangwei.platform.masterdata;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 终端报告与当前数据库的口径对齐服务（D11/BIZ-17）：
 * 静态报告保留为历史快照（批次 202611，生成日 2026-11-12），
 * 受控报告接口与页面顶部横幅实时显示当前数据库批次统计，并提供从数据库直接生成的当前排名 HTML。
 */
@Service
@RequiredArgsConstructor
public class TerminalReportService {

    public static final String STATIC_SNAPSHOT_DATE = "2026-11-12";
    public static final String STATIC_SNAPSHOT_BATCH = "202611";
    private static final Pattern BATCH_PATTERN = Pattern.compile("\\d{6}");

    private final JdbcTemplate jdbcTemplate;

    public Map<String, Object> summary(String batchYm) {
        String batch = resolveBatch(batchYm);
        List<Map<String, Object>> warningRows = jdbcTemplate.queryForList("""
                SELECT COUNT(*) AS total,
                       COUNT(*) FILTER (WHERE level = '高') AS high,
                       COUNT(*) FILTER (WHERE level = '中') AS mid,
                       COUNT(*) FILTER (WHERE level = '低') AS low,
                       COUNT(*) FILTER (WHERE level IN ('高', '中')) AS alerted,
                       COUNT(DISTINCT terminal) AS distinct_terminals,
                       COUNT(DISTINCT product) AS distinct_products
                FROM public.terminal_warning_record WHERE batch_ym = ?
                """, batch);
        Map<String, Object> warning = warningRows.isEmpty() ? new LinkedHashMap<>() : new LinkedHashMap<>(warningRows.get(0));
        long total = num(warning.get("total"));
        long high = num(warning.get("high"));
        long mid = num(warning.get("mid"));
        long low = num(warning.get("low"));
        long alerted = num(warning.get("alerted"));
        long terminals = num(warning.get("distinct_terminals"));
        long products = num(warning.get("distinct_products"));

        List<Map<String, Object>> rankRows = jdbcTemplate.queryForList("""
                SELECT COUNT(*) AS row_count, COUNT(DISTINCT terminal) AS terminal_count,
                       COALESCE(MIN(rank_no), 0) AS min_rank, COALESCE(MAX(rank_no), 0) AS max_rank
                FROM public.terminal_rank WHERE batch_ym = ?
                """, batch);
        Map<String, Object> rank = rankRows.isEmpty() ? new LinkedHashMap<>() : new LinkedHashMap<>(rankRows.get(0));
        List<Map<String, Object>> skuRows = jdbcTemplate.queryForList("""
                SELECT COUNT(*) AS row_count, COALESCE(MIN(rank_no), 0) AS min_rank,
                       COALESCE(MAX(rank_no), 0) AS max_rank
                FROM public.sku_rank WHERE batch_ym = ?
                """, batch);
        Map<String, Object> sku = skuRows.isEmpty() ? new LinkedHashMap<>() : new LinkedHashMap<>(skuRows.get(0));

        Map<String, Object> db = new LinkedHashMap<>();
        db.put("batchYm", batch);
        db.put("total", total);
        db.put("high", high);
        db.put("mid", mid);
        db.put("low", low);
        db.put("alerted", alerted);
        db.put("distinctTerminals", terminals);
        db.put("distinctProducts", products);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("batchYm", batch);
        result.put("generatedAt", OffsetDateTime.now().toString());
        result.put("dataSource", "DATABASE");
        result.put("staticReportIsHistoricalSnapshot", true);
        result.put("staticSnapshotDate", STATIC_SNAPSHOT_DATE);
        result.put("staticSnapshotBatch", STATIC_SNAPSHOT_BATCH);
        result.put("snapshotNote", "静态 HTML 报告为 " + STATIC_SNAPSHOT_DATE + " 生成的历史快照（批次 "
                + STATIC_SNAPSHOT_BATCH + "）；当前数据库统计以 dataSource=DATABASE 的字段为准。");
        result.put("database", db);
        result.put("terminalRank", rank);
        result.put("skuRank", sku);
        return result;
    }

    public List<Map<String, Object>> ranking(String batchYm, Integer topN) {
        String batch = resolveBatch(batchYm);
        int limit = topN == null ? 100 : Math.max(1, Math.min(topN, 200));
        return jdbcTemplate.queryForList("""
                SELECT rank_no, terminal, cust_type, party_id, province, amount2026, amount2025, yoy
                FROM public.terminal_rank WHERE batch_ym = ?
                ORDER BY rank_no LIMIT ?
                """, batch, limit);
    }

    public List<String> batches() {
        return jdbcTemplate.queryForList(
                "SELECT DISTINCT batch_ym FROM public.terminal_warning_record ORDER BY batch_ym DESC",
                String.class);
    }

    public Map<String, Object> emailView(String batchYm) {
        Map<String, Object> summary = summary(batchYm);
        String batch = String.valueOf(summary.get("batchYm"));
        List<Map<String, Object>> top = ranking(batch, 10);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("subject", "终端客户异常预警 · 批次 " + batch + "（当前数据库口径）");
        result.put("snapshot", summary);
        result.put("topTerminals", top);
        result.put("note", "前端静态邮件 HTML 为历史快照；发送前请以本接口返回的当前数据库统计为准。");
        return result;
    }

    public String snapshotBanner(String fileName, String batchYm) {
        Map<String, Object> summary = summary(batchYm);
        Map<String, Object> db = cast(summary.get("database"));
        String batch = String.valueOf(summary.get("batchYm"));
        StringBuilder sb = new StringBuilder();
        sb.append("<div id=\"dsh-report-snapshot-banner\" style=\"position:sticky;top:0;z-index:9999;")
                .append("background:#fff7e6;border-bottom:2px solid #d97706;color:#7c2d12;")
                .append("font:13px/1.6 'Microsoft YaHei',sans-serif;padding:10px 16px;\">")
                .append("<b>历史快照提示：</b>本静态报告生成于 ").append(STATIC_SNAPSHOT_DATE)
                .append("（批次 ").append(STATIC_SNAPSHOT_BATCH)
                .append("）。当前数据库批次 ").append(esc(batch)).append("：")
                .append("异常 ").append(db.get("total")).append(" 条，高 ").append(db.get("high"))
                .append(" / 中 ").append(db.get("mid")).append(" / 低 ").append(db.get("low"))
                .append("，预警 ").append(db.get("alerted")).append(" 条；当前排名接口：")
                .append("<a href=\"/api/v1/reports/current/summary?batch_ym=").append(esc(batch))
                .append("\" target=\"_blank\" rel=\"noopener\">/api/v1/reports/current/summary?batch_ym=")
                .append(esc(batch)).append("</a>；当前排名 HTML：")
                .append("<a href=\"/api/v1/reports/current/ranking.html?batch_ym=").append(esc(batch))
                .append("\" target=\"_blank\" rel=\"noopener\">点此查看</a>")
                .append("（文件：").append(esc(fileName)).append("）</div>");
        return sb.toString();
    }

    public String rankingHtml(String batchYm, Integer topN) {
        String batch = resolveBatch(batchYm);
        List<Map<String, Object>> rows = ranking(batch, topN);
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html><html lang=\"zh-CN\"><head><meta charset=\"UTF-8\">")
                .append("<title>终端客户排名（当前数据库）</title>")
                .append("<style>body{font-family:'Microsoft YaHei',sans-serif;padding:18px;color:#1c2733}")
                .append("table{border-collapse:collapse;width:100%;font-size:13px}")
                .append("th,td{border:1px solid #dbe3ee;padding:6px 8px;text-align:left}")
                .append("th{background:#eef4ff;color:#002fa7} .note{color:#7c2d12;background:#fff7e6;")
                .append("padding:8px 12px;border:1px solid #f0c36a;margin-bottom:12px}</style></head><body>")
                .append("<h2>终端客户排名（当前数据库生成）</h2>")
                .append("<div class=\"note\">批次 ").append(esc(batch))
                .append("；本页由后端实时读取 terminal_rank 生成，非历史静态快照。生成时间 ")
                .append(esc(OffsetDateTime.now().toString())).append("</div>")
                .append("<table><thead><tr><th>排名</th><th>终端</th><th>机构属性</th><th>省份</th>")
                .append("<th>2026累计</th><th>2025同期</th><th>同比</th></tr></thead><tbody>");
        for (Map<String, Object> r : rows) {
            sb.append("<tr><td>").append(esc(r.get("rank_no"))).append("</td><td>")
                    .append(esc(r.get("terminal"))).append("</td><td>").append(esc(r.get("cust_type")))
                    .append("</td><td>").append(esc(r.get("province"))).append("</td><td>")
                    .append(esc(r.get("amount2026"))).append("</td><td>").append(esc(r.get("amount2025")))
                    .append("</td><td>").append(esc(r.get("yoy"))).append("</td></tr>");
        }
        sb.append("</tbody></table></body></html>");
        return sb.toString();
    }

    private String resolveBatch(String batchYm) {
        if (batchYm != null && !batchYm.isBlank()) {
            String b = batchYm.trim();
            if (!BATCH_PATTERN.matcher(b).matches()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "批次格式必须为 YYYYMM");
            }
            return b;
        }
        List<String> rows = jdbcTemplate.queryForList(
                "SELECT batch_ym FROM public.terminal_warning_record ORDER BY batch_ym DESC LIMIT 1",
                String.class);
        return rows.isEmpty() ? STATIC_SNAPSHOT_BATCH : rows.get(0);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> cast(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    private long num(Object o) {
        if (o == null) return 0L;
        if (o instanceof Number n) return n.longValue();
        try {
            return new BigDecimal(String.valueOf(o)).longValue();
        } catch (Exception e) {
            return 0L;
        }
    }

    private String esc(Object o) {
        if (o == null) return "";
        return String.valueOf(o).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
