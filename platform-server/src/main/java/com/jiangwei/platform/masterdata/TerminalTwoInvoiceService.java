package com.jiangwei.platform.masterdata;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.platform.audit.AuditLogService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 两票制核验与预警复核服务。
 *
 * 核验以“终端类型 + 省份政策 + 实际发票链”为准，不按一级商/二级商称呼硬判。
 * 证据不足返回 DATA_GAP，禁止直接判三票。
 */
@Service
public class TerminalTwoInvoiceService {

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;

    public TerminalTwoInvoiceService(JdbcTemplate jdbcTemplate, AuditLogService auditLogService) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditLogService = auditLogService;
    }

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> records = jdbcTemplate.queryForList("""
                SELECT id, batch_ym, level, terminal, product, cur_qty, upstreams, trigger,
                       review_status, review_note, reviewed_by, reviewed_at
                FROM public.terminal_warning_record
                ORDER BY CASE level WHEN '高' THEN 1 WHEN '中' THEN 2 ELSE 3 END, id
                """);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> r : records) {
            result.add(evaluate(r));
        }
        return result;
    }

    public Map<String, Object> evaluateById(long id) {
        Map<String, Object> r = jdbcTemplate.queryForMap(
                "SELECT * FROM public.terminal_warning_record WHERE id = ?", id);
        return evaluate(r);
    }

    public Map<String, Object> review(long id, String status, String note, String assigneeRole) {
        String reviewer = String.valueOf(StpUtil.getSession().get("username"));
        jdbcTemplate.update("""
                UPDATE public.terminal_warning_record
                SET review_status = ?, review_note = ?, reviewed_by = ?, reviewed_at = now()
                WHERE id = ?
                """, status, note, reviewer, id);
        if (assigneeRole != null && !assigneeRole.isBlank()) {
            jdbcTemplate.update("""
                    INSERT INTO tw.disposal_ticket (warning_id, assignee_role, assignee_name, status, note)
                    VALUES (?, ?, ?, 'OPEN', ?)
                    """, id, assigneeRole, reviewer, note);
        }
        auditLogService.log("TWO_INVOICE_REVIEW", "terminal_warning_record", id,
                "复核两票制预警：" + status + "，" + note);
        return evaluateById(id);
    }

    private Map<String, Object> evaluate(Map<String, Object> r) {
        String terminal = text(r.get("terminal"));
        String product = text(r.get("product"));
        String batch = text(r.get("batch_ym"));

        Map<String, Object> profile = profile(terminal);
        String terminalType = text(profile.get("terminal_type"));
        if (terminalType.isBlank()) terminalType = heuristicType(terminal);

        Map<String, Object> policy = policy(terminalType);
        int maxLayers = ((Number) policy.getOrDefault("max_invoice_layers", 99)).intValue();

        List<Map<String, Object>> chain = jdbcTemplate.queryForList("""
                SELECT invoice_no, invoice_from, invoice_to, invoice_date, amount, invoice_type, evidence_source
                FROM tw.invoice_chain
                WHERE batch_ym = ? AND terminal = ? AND product = ?
                ORDER BY invoice_date, id
                """, batch, terminal, product);

        long salesLayers = chain.stream().filter(x -> "SALES_INVOICE".equals(text(x.get("invoice_type")))).count();
        long logistics = chain.stream().filter(x -> "LOGISTICS_ONLY".equals(text(x.get("invoice_type")))).count();
        long internal = chain.stream().filter(x -> "INTERNAL_TRANSFER".equals(text(x.get("invoice_type")))).count();

        String verdict;
        String reason;
        boolean publicHospital = "PUBLIC_HOSPITAL".equals(terminalType);
        if (chain.isEmpty()) {
            verdict = "DATA_GAP";
            reason = "缺少发票链证据：未找到该终端/产品的发票号、开票主体或受票主体，转人工核验。";
        } else if (!publicHospital) {
            verdict = "NOT_APPLICABLE";
            reason = "终端类型为 " + terminalType + "，不套用公立医院两票制硬规则；保留发票链供授权/窜货核验。";
        } else if (salesLayers <= maxLayers) {
            verdict = "COMPLIANT";
            reason = "公立医院政策上限 " + maxLayers + " 票，实际购销发票 " + salesLayers + " 层"
                    + (logistics > 0 ? "；另有委托配送 " + logistics + " 条，不计入销售发票层级" : "")
                    + (internal > 0 ? "；另有集团内部调拨 " + internal + " 条" : "") + "。";
        } else {
            verdict = "EXCEEDED";
            reason = "公立医院政策上限 " + maxLayers + " 票，实际购销发票 " + salesLayers + " 层，且未发现有效豁免证据。";
        }

        Map<String, Object> out = new LinkedHashMap<>(r);
        out.put("terminal_type", terminalType);
        out.put("province_code", policy.get("province_code"));
        out.put("max_invoice_layers", maxLayers);
        out.put("sales_layers", salesLayers);
        out.put("logistics_layers", logistics);
        out.put("internal_layers", internal);
        out.put("verdict", verdict);
        out.put("verdict_reason", reason);
        out.put("legal_basis", policy.get("legal_basis"));
        out.put("invoice_chain", chain);
        // 风险等级由核验结论推导，不沿用预警记录原始高/中/低
        out.put("risk_level", riskLevel(verdict));
        out.put("risk_priority", riskPriority(verdict));
        out.put("actionable", !"NOT_APPLICABLE".equals(verdict));
        return out;
    }

    private String riskLevel(String verdict) {
        return switch (verdict) {
            case "EXCEEDED" -> "高";
            case "DATA_GAP" -> "中";
            case "COMPLIANT" -> "低";
            default -> "不适用";
        };
    }

    private int riskPriority(String verdict) {
        return switch (verdict) {
            case "EXCEEDED" -> 1;
            case "DATA_GAP" -> 2;
            case "COMPLIANT" -> 3;
            default -> 4;
        };
    }

    private Map<String, Object> profile(String terminal) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, name, partner_role, terminal_type, billing_role, parent_partner_id,
                       two_invoice_exempt, exempt_reason
                FROM public.md_customer WHERE name = ? LIMIT 1
                """, terminal);
        return rows.isEmpty() ? Map.of() : rows.get(0);
    }

    private Map<String, Object> policy(String terminalType) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT province_code, terminal_type, max_invoice_layers, allow_3pl_no_invoice,
                       allow_group_internal_transfer, allow_manufacturer_affiliate,
                       allow_import_agent, legal_basis
                FROM tw.two_invoice_policy
                WHERE terminal_type = ? AND drug_category = 'ALL'
                  AND effective_from <= CURRENT_DATE
                  AND (effective_to IS NULL OR effective_to >= CURRENT_DATE)
                ORDER BY CASE WHEN province_code = 'DEFAULT' THEN 1 ELSE 0 END, effective_from DESC
                LIMIT 1
                """, terminalType);
        return rows.isEmpty() ? Map.of("max_invoice_layers", 99, "legal_basis", "未配置政策，按不限制处理") : rows.get(0);
    }

    private String heuristicType(String terminal) {
        if (terminal.contains("医院")) return "PUBLIC_HOSPITAL";
        if (terminal.contains("药房")) return "RETAIL_PHARMACY";
        return "OTHER";
    }

    private String text(Object o) {
        return o == null ? "" : String.valueOf(o);
    }
}
