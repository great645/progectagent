package com.jiangwei.platform.masterdata;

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

    public record TableSpec(String key, String schema, String table, String label) {
    }

    private static final LinkedHashMap<String, TableSpec> TABLES = new LinkedHashMap<>();

    static {
        add("drugs", "sales", "product", "药品原始表 sales.product");
        add("customers", "public", "md_customer", "客户原始表 md_customer");
        add("suppliers", "public", "md_supplier", "供应商原始表 md_supplier");
        add("warehouses", "public", "md_warehouse", "仓库原始表 md_warehouse");
        add("departments", "public", "md_department", "组织原始表 md_department");
        add("users", "public", "sys_user", "用户原始表 sys_user");
        add("warning_records", "public", "terminal_warning_record", "预警结果表 terminal_warning_record");
        add("terminal_rank", "public", "terminal_rank", "终端排名表 terminal_rank");
        add("sku_rank", "public", "sku_rank", "SKU 排名表 sku_rank");
        add("raw_ddi", "public", "raw_ddi_daily_flow", "DDI 日流向原始表 raw_ddi_daily_flow");
        add("raw_ogn", "public", "raw_ogn_monthly_flow", "OGN 月度原始表 raw_ogn_monthly_flow");
        add("raw_scan", "public", "raw_scan_detail", "扫码明细原始表 raw_scan_detail");
    }

    private static void add(String key, String schema, String table, String label) {
        TABLES.put(key, new TableSpec(key, schema, table, label));
    }

    public List<Map<String, Object>> listTables() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (TableSpec spec : TABLES.values()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("key", spec.key());
            item.put("schema", spec.schema());
            item.put("table", spec.table());
            item.put("label", spec.label());
            item.put("rowCount", count(spec));
            item.put("columns", columns(spec));
            result.add(item);
        }
        return result;
    }

    public Map<String, Object> readTable(String key, int limit, int offset) {
        TableSpec spec = TABLES.get(key);
        if (spec == null) {
            throw new IllegalArgumentException("未知原始表：" + key);
        }
        int safeLimit = Math.max(1, Math.min(limit, 200));
        int safeOffset = Math.max(0, offset);
        String sql = "SELECT * FROM " + quote(spec.schema()) + "." + quote(spec.table())
                + " LIMIT " + safeLimit + " OFFSET " + safeOffset;
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("key", spec.key());
        result.put("schema", spec.schema());
        result.put("table", spec.table());
        result.put("label", spec.label());
        result.put("rowCount", count(spec));
        result.put("columns", columns(spec));
        result.put("limit", safeLimit);
        result.put("offset", safeOffset);
        result.put("rows", rows);
        return result;
    }

    private long count(TableSpec spec) {
        Long value = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM " + quote(spec.schema()) + "." + quote(spec.table()), Long.class);
        return value == null ? 0 : value;
    }

    private List<Map<String, Object>> columns(TableSpec spec) {
        return jdbcTemplate.queryForList("""
                SELECT column_name, data_type, is_nullable, ordinal_position
                FROM information_schema.columns
                WHERE table_schema = ? AND table_name = ?
                ORDER BY ordinal_position
                """, spec.schema(), spec.table()).stream()
                .map(row -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("name", row.get("column_name"));
                    m.put("type", row.get("data_type"));
                    m.put("nullable", "YES".equals(row.get("is_nullable")));
                    m.put("position", row.get("ordinal_position"));
                    return m;
                })
                .toList();
    }

    private String quote(String identifier) {
        return "\"" + identifier.replace("\"", "\"\"") + "\"";
    }
}
