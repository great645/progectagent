package com.jiangwei.platform.masterdata;

import com.jiangwei.platform.finance.CurrentActor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

/** 主档、销售、终端映射共用当日归属。历史订单仍按单据上的区域和代表授权。 */
public final class CustomerAccess {
    private CustomerAccess() {}

    public static final String ACTIVE = "a.effective_from <= CURRENT_DATE "
            + "AND (a.effective_to IS NULL OR a.effective_to >= CURRENT_DATE)";

    public static void append(StringBuilder where, List<Object> params, CurrentActor.Actor actor) {
        boolean rep = "SALES_REP".equalsIgnoreCase(actor.role());
        if (!rep && !"SALES_MANAGER".equalsIgnoreCase(actor.role())) return;
        Long key = rep ? actor.userId() : actor.regionId();
        if (key == null) {
            where.append(" AND FALSE");
            return;
        }
        where.append(" AND EXISTS (SELECT 1 FROM sales.customer_assignment a WHERE a.customer_id = c.id AND ")
                .append(rep ? "a.rep_id = ?" : "a.region_id = ?").append(" AND ").append(ACTIVE).append(")");
        params.add(key);
    }

    public static void require(JdbcTemplate jdbc, CurrentActor.Actor actor, long customerId) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM public.md_customer c WHERE c.id = ?");
        List<Object> args = new ArrayList<>();
        args.add(customerId);
        int original = sql.length();
        append(sql, args, actor);
        if (sql.length() == original) return;
        if (!Long.valueOf(1L).equals(jdbc.queryForObject(sql.toString(), Long.class, args.toArray()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "客户不在当前有效归属范围，请联系销售负责人核对");
        }
    }

    /** Postgres 行版本仅作为不透明乐观锁，已有批量接口仍接受无版本请求。 */
    public static void checkVersion(JdbcTemplate jdbc, String table, Long id, Object expected) {
        if (id == null || expected == null) return;
        if (!List.of("public.md_customer", "public.md_supplier", "sales.product").contains(table)) {
            throw new IllegalArgumentException("无效主档");
        }
        var rows = jdbc.queryForList("SELECT xmin::text FROM " + table + " WHERE id = ? FOR UPDATE", String.class, id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "主档已不存在");
        if (!rows.get(0).equals(expected.toString())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "资料已被其他人更新，请刷新核对后再保存");
        }
    }

    public static void checkAlias(JdbcTemplate jdbc, Long customerId, String alias) {
        if (alias == null) return;
        var owners = jdbc.queryForList("""
                SELECT partner_id FROM public.md_terminal_alias
                WHERE lower(btrim(alias_name)) = lower(btrim(?)) AND COALESCE(status,'ACTIVE') = 'ACTIVE'
                FOR UPDATE
                """, Long.class, alias);
        if (!owners.isEmpty() && !owners.get(0).equals(customerId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "该名称已映射其他客户，请先核对终端别名");
        }
    }
}
