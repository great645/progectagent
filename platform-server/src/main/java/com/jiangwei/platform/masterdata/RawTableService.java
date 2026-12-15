package com.jiangwei.platform.masterdata;

import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.ragkb.exception.BizException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 主数据原始表浏览器。
 *
 * <p>只读取数据库中的原始表、原始列名和原始值，不做清洗、不生成质量分、
 * 不把字段映射成业务口径。后续收到数据报告后，可以在这里增加源表映射。</p>
 */
@Service
@RequiredArgsConstructor
public class RawTableService {

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;

    public record TableSpec(String key, String schema, String table, String label, String displayName) {
    }

    private static final LinkedHashMap<String, TableSpec> TABLES = new LinkedHashMap<>();

    /** 永不返回给浏览器的敏感列（密码哈希、令牌、密钥等）。 */
    private static final Set<String> NEVER_RETURN_COLUMNS = Set.of(
            "password_hash", "password", "salt", "secret", "token", "api_key", "private_key");

    /** 需要脱敏展示的个人信息/联系方式列。 */
    private static final Set<String> MASKED_COLUMNS = Set.of(
            "email", "phone", "contact", "id_card", "bank_account", "address");

    /**
     * 表级列白名单：白名单内的列才会被查询与展示。
     * 用户表禁止返回 password_hash / email 等敏感列。
     */
    private static final Map<String, Set<String>> COLUMN_WHITELIST = Map.of(
            "users", Set.of(
                    "id", "username", "display_name", "role", "department_id",
                    "region_id", "pending_promotion", "created_at", "updated_at"));

    private static final Set<String> FINANCE_ROLES = Set.of("ADMIN", "MANAGEMENT");

    private static final Map<String, String> COLUMN_NAMES = Map.ofEntries(
            Map.entry("id", "序号"),
            Map.entry("batch_ym", "批次"),
            Map.entry("level", "风险等级"),
            Map.entry("terminal", "终端客户"),
            Map.entry("terminal_raw", "终端原始名称"),
            Map.entry("product", "产品"),
            Map.entry("cur_qty", "当月数量"),
            Map.entry("upstreams", "上游客户"),
            Map.entry("y25_avg", "2025月均"),
            Map.entry("y25_n", "2025月份数"),
            Map.entry("y25_max", "2025最高"),
            Map.entry("y26_avg", "2026月均"),
            Map.entry("y26_n", "2026月份数"),
            Map.entry("y26_max", "2026最高"),
            Map.entry("scan_type", "扫码类型"),
            Map.entry("scan_avg", "扫码月均"),
            Map.entry("scan_n", "扫码月份数"),
            Map.entry("scan_cur", "扫码当月"),
            Map.entry("r25", "较2025倍数"),
            Map.entry("r26", "较2026倍数"),
            Map.entry("rs", "较扫码倍数"),
            Map.entry("r25max", "较2025最高"),
            Map.entry("r26max", "较2026最高"),
            Map.entry("trigger", "触发指标"),
            Map.entry("party_id", "客户编码"),
            Map.entry("rank_no", "排名"),
            Map.entry("cust_type", "机构属性"),
            Map.entry("province", "省份"),
            Map.entry("amount2026", "2026累计"),
            Map.entry("amount2025", "2025同期"),
            Map.entry("yoy", "同比"),
            Map.entry("terminal_count", "覆盖终端数"),
            Map.entry("category", "品类"),
            Map.entry("cost", "成本"),
            Map.entry("unit_price", "单价"),
            Map.entry("name", "名称"),
            Map.entry("code", "编码"),
            Map.entry("status", "状态"),
            Map.entry("created_at", "创建时间"),
            Map.entry("updated_at", "更新时间"),
            Map.entry("username", "用户名"),
            Map.entry("display_name", "显示名称"),
            Map.entry("role", "角色"),
            Map.entry("region", "区域"),
            Map.entry("region_id", "区域ID"),
            Map.entry("credit_limit", "授信额度"),
            Map.entry("payment_terms_days", "账期天数"),
            Map.entry("contact", "联系人"),
            Map.entry("phone", "电话"),
            Map.entry("type", "类型"),
            Map.entry("location", "位置"),
            Map.entry("capacity", "容量"),
            Map.entry("manager", "负责人"),
            Map.entry("cost_center", "成本中心"),
            Map.entry("headcount", "人数"),
            Map.entry("sku_code", "产品编码"),
            Map.entry("generic_name", "通用名"),
            Map.entry("dosage_form", "剂型"),
            Map.entry("specification", "规格"),
            Map.entry("unit", "单位"),
            Map.entry("manufacturer", "生产企业"),
            Map.entry("shelf_life_months", "有效期(月)"),
            Map.entry("storage_condition", "储存条件"),
            Map.entry("therapeutic_area", "治疗领域"),
            Map.entry("gmp_certified", "GMP认证"),
            Map.entry("scan_tot", "扫码累计"),
            Map.entry("qty", "数量"),
            Map.entry("sls_year", "销售年份"),
            Map.entry("mo", "月份"),
            Map.entry("monthly_json", "月度明细")
    );

    static {
        add("drugs", "sales", "product", "药品主数据", "药品主数据");
        add("customers", "public", "md_customer", "客户主数据", "客户主数据");
        add("suppliers", "public", "md_supplier", "供应商主数据", "供应商主数据");
        add("warehouses", "public", "md_warehouse", "仓库主数据", "仓库主数据");
        add("departments", "public", "md_department", "组织主数据", "组织主数据");
        add("users", "public", "sys_user", "用户主数据", "用户主数据");
        add("warning_records", "public", "terminal_warning_record", "预警结果", "预警结果");
        add("terminal_rank", "public", "terminal_rank", "终端排名", "终端排名");
        add("sku_rank", "public", "sku_rank", "产品排名", "产品排名");
        add("raw_ddi", "public", "raw_ddi_daily_flow", "日流向", "日流向");
        add("raw_ogn", "public", "raw_ogn_monthly_flow", "历史月度流向", "历史月度流向");
        add("raw_scan", "public", "raw_scan_detail", "扫码明细", "扫码明细");
        add("org_company", "org", "company", "公司", "公司");
        add("org_region", "org", "region", "大区", "大区");
        add("org_position", "org", "position", "岗位", "岗位");
        add("org_title", "org", "title", "职称", "职称");
        add("org_employee", "org", "employee", "员工", "员工");
        add("two_invoice_policy", "tw", "two_invoice_policy", "两票制政策", "两票制政策");
        add("invoice_chain", "tw", "invoice_chain", "发票链证据", "发票链证据");
        add("sc_inventory", "public", "sc_inventory", "库存批次", "库存批次");
        add("sc_purchase", "public", "sc_purchase_order", "采购订单", "采购订单");
        add("sc_outbound", "sc", "outbound_delivery", "销售出库单", "销售出库单");
        add("sc_outbound_batch", "sc", "outbound_delivery_batch", "出库批次明细", "出库批次明细");
        add("sc_qualification", "sc", "supplier_qualification", "供应商首营资质", "供应商首营资质");
        add("sc_replenishment", "sc", "replenishment_plan", "补货建议", "补货建议");
        add("sc_recall", "sc", "recall_task", "召回任务", "召回任务");
        add("sc_supplier_eval", "sc", "supplier_eval", "供应商绩效", "供应商绩效");
        add("fin_invoice", "public", "fin_invoice", "财务发票", "财务发票");
        add("fin_payment", "public", "fin_payment", "回款流水", "回款流水");
        add("fin_expense", "public", "fin_expense", "费用单", "费用单");
        add("fin_budget", "public", "fin_budget", "预算", "预算");
        add("fin_payroll", "fin", "payroll_adjustment", "工资调整", "工资调整");
        add("fin_payment_plan", "fin", "payment_plan", "支付计划", "支付计划");
        add("perf_target", "perf", "sales_target_plan", "销售目标", "销售目标");
        add("perf_scorecard", "perf", "scorecard", "绩效评分", "绩效评分");
        add("perf_bonus", "perf", "bonus_rule", "奖金规则", "奖金规则");
    }

    private static void add(String key, String schema, String table, String label, String displayName) {
        TABLES.put(key, new TableSpec(key, schema, table, label, displayName));
    }

    public List<Map<String, Object>> listTables(String role) {
        String normalizedRole = normalizeRole(role);
        requireRoleAllowed(normalizedRole);
        List<Map<String, Object>> result = new ArrayList<>();
        for (TableSpec spec : TABLES.values()) {
            if (!canAccess(normalizedRole, spec.key())) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("key", spec.key());
            item.put("schema", spec.schema());
            item.put("table", spec.table());
            item.put("label", spec.label());
            item.put("displayName", spec.displayName());
            item.put("rowCount", count(spec));
            item.put("columns", columns(spec));
            result.add(item);
        }
        return result;
    }

    public Map<String, Object> readTable(String key, int limit, int offset, String role) {
        String normalizedRole = normalizeRole(role);
        requireRoleAllowed(normalizedRole);
        if (!FINANCE_ROLES.contains(normalizedRole) && !isFinanceKey(key)) {
            throw BizException.forbidden("无权访问原始表：" + key);
        }
        TableSpec spec = TABLES.get(key);
        if (spec == null) {
            throw BizException.notFound("未知原始表：" + key);
        }
        if (!canAccess(normalizedRole, key)) {
            throw BizException.forbidden("无权访问原始表：" + key);
        }
        int safeLimit = Math.max(1, Math.min(limit, 200));
        int safeOffset = Math.max(0, offset);
        List<String> rawColumns = allowedColumnNames(spec);
        List<Map<String, Object>> rows;
        if (rawColumns.isEmpty()) {
            rows = List.of();
        } else {
            String projection = rawColumns.stream()
                    .map(this::quote)
                    .reduce((a, b) -> a + ", " + b)
                    .orElse("1");
            String sql = "SELECT " + projection + " FROM " + quote(spec.schema()) + "." + quote(spec.table())
                    + " LIMIT " + safeLimit + " OFFSET " + safeOffset;
            rows = jdbcTemplate.queryForList(sql).stream()
                    .map(row -> sanitizeRow(row, rawColumns))
                    .toList();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("key", spec.key());
        result.put("schema", spec.schema());
        result.put("table", spec.table());
        result.put("label", spec.label());
        result.put("displayName", spec.displayName());
        result.put("rowCount", count(spec));
        result.put("columns", columns(spec));
        result.put("limit", safeLimit);
        result.put("offset", safeOffset);
        result.put("rows", rows);
        if (isSensitiveKey(key)) {
            auditLogService.log("RAW_TABLE_READ", "raw:" + key, key,
                    "读取敏感原始表 " + key + "，limit=" + safeLimit + "，offset=" + safeOffset
                            + "，role=" + normalizedRole);
        }
        return result;
    }

    private String normalizeRole(String role) {
        return role == null ? "" : role.trim().toUpperCase(Locale.ROOT);
    }

    private void requireRoleAllowed(String role) {
        if (!FINANCE_ROLES.contains(role) && !"FINANCE".equals(role)) {
            throw BizException.forbidden("仅管理员/管理层可访问原始表，财务角色仅可只读财务表");
        }
    }

    private boolean canAccess(String role, String key) {
        if (FINANCE_ROLES.contains(role)) {
            return true;
        }
        return "FINANCE".equals(role) && isFinanceKey(key);
    }

    private boolean isFinanceKey(String key) {
        return key != null && key.startsWith("fin_");
    }

    private boolean isSensitiveKey(String key) {
        return isFinanceKey(key) || Set.of("users", "org_employee", "customers", "suppliers").contains(key);
    }

    private List<String> allowedColumnNames(TableSpec spec) {
        List<String> columns = jdbcTemplate.queryForList("""
                SELECT column_name
                FROM information_schema.columns
                WHERE table_schema = ? AND table_name = ?
                ORDER BY ordinal_position
                """, String.class, spec.schema(), spec.table());
        Set<String> whitelist = COLUMN_WHITELIST.get(spec.key());
        return columns.stream()
                .map(c -> c.toLowerCase(Locale.ROOT))
                .filter(c -> !NEVER_RETURN_COLUMNS.contains(c))
                .filter(c -> whitelist == null || whitelist.contains(c))
                .toList();
    }

    private Map<String, Object> sanitizeRow(Map<String, Object> row, List<String> allowedColumns) {
        Map<String, Object> sanitized = new LinkedHashMap<>();
        for (String column : allowedColumns) {
            if (!row.containsKey(column) || NEVER_RETURN_COLUMNS.contains(column)) {
                continue;
            }
            Object value = row.get(column);
            sanitized.put(column, MASKED_COLUMNS.contains(column) ? maskValue(column, value) : value);
        }
        return sanitized;
    }

    private Object maskValue(String column, Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value);
        if (text.isBlank()) {
            return text;
        }
        if ("email".equals(column)) {
            int at = text.indexOf('@');
            if (at <= 0) {
                return "***";
            }
            String local = text.substring(0, at);
            String visible = local.substring(0, Math.min(2, local.length()));
            return visible + "***" + text.substring(at);
        }
        if ("phone".equals(column)) {
            if (text.length() <= 4) {
                return "***";
            }
            return text.substring(0, Math.min(3, text.length() - 4)) + "****"
                    + text.substring(text.length() - 4);
        }
        if ("contact".equals(column)) {
            return text.substring(0, 1) + "**";
        }
        return "***";
    }

    private long count(TableSpec spec) {
        Long value = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + quote(spec.schema()) + "." + quote(spec.table()), Long.class);
        return value == null ? 0 : value;
    }

    private List<Map<String, Object>> columns(TableSpec spec) {
        Set<String> allowed = new HashSet<>(allowedColumnNames(spec));
        return jdbcTemplate.queryForList("""
                SELECT column_name, data_type, is_nullable, ordinal_position
                FROM information_schema.columns
                WHERE table_schema = ? AND table_name = ?
                ORDER BY ordinal_position
                """, spec.schema(), spec.table()).stream()
                .filter(row -> allowed.contains(String.valueOf(row.get("column_name")).toLowerCase(Locale.ROOT)))
                .map(row -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", row.get("column_name"));
                    m.put("display", COLUMN_NAMES.getOrDefault(String.valueOf(row.get("column_name")),
                            String.valueOf(row.get("column_name"))));
                    m.put("type", row.get("data_type"));
                    m.put("typeName", typeName(String.valueOf(row.get("data_type"))));
                    m.put("nullable", "YES".equals(row.get("is_nullable")));
                    m.put("position", row.get("ordinal_position"));
                    return m;
                })
                .toList();
    }

    private String typeName(String type) {
        if (type == null) return "";
        return switch (type) {
            case "bigint", "integer", "smallint" -> "整数";
            case "numeric", "double precision", "real" -> "数值";
            case "character varying", "varchar", "text", "character" -> "文本";
            case "timestamp without time zone", "timestamp with time zone", "timestamp" -> "时间";
            case "date" -> "日期";
            case "boolean" -> "布尔";
            case "jsonb", "json" -> "JSON";
            default -> type;
        };
    }

    private String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
