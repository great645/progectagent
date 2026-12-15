package com.jiangwei.platform.masterdata;

import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.finance.CurrentActor;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 主数据统一读写：客户/供应商/产品/终端别名/终端 SKU 映射。
 *
 * <p>D9：唯一约束 + 幂等 upsert + 批量导入先整体校验再写入 + 分页 + 短时本地缓存。
 * 写操作统一审计；原始表浏览器仍在 RawTableService，按角色隔离。</p>
 */
@Service
@RequiredArgsConstructor
public class MasterDataService {

    private static final Set<String> READ_ROLES = Set.of(
            "ADMIN", "MANAGEMENT", "FINANCE", "SUPPLY_CHAIN", "HR",
            "SALES_REP", "SALES_MANAGER", "SALES_DIRECTOR");
    private static final Set<String> WRITE_ROLES = Set.of("ADMIN", "MANAGEMENT");
    private static final long CACHE_TTL_MS = 15_000L;

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;

    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    private record CacheEntry(Map<String, Object> value, long expiresAt) {
    }

    // ------------------------------------------------------------------ 列表（分页 + 缓存）

    public Map<String, Object> listCustomers(CurrentActor.Actor actor, int page, int size,
                                             String keyword, String status) {
        requireRead(actor);
        int p = Math.max(0, page);
        int s = Math.min(Math.max(1, size), 100);
        String cacheKey = "customers:" + role(actor) + ":" + actor.userId() + ":" + actor.regionId()
                + ":" + p + ":" + s + ":" + nvl(keyword) + ":" + nvl(status);
        return cached(cacheKey, () -> {
            List<Object> params = new ArrayList<>();
            StringBuilder where = new StringBuilder(" WHERE 1=1");
            appendCustomerScope(where, params, actor);
            if (keyword != null && !keyword.isBlank()) {
                where.append(" AND (lower(c.code) LIKE ? OR lower(c.name) LIKE ?)");
                String like = "%" + keyword.trim().toLowerCase(Locale.ROOT) + "%";
                params.add(like);
                params.add(like);
            }
            if (status != null && !status.isBlank()) {
                where.append(" AND c.status = ?");
                params.add(status.trim().toUpperCase(Locale.ROOT));
            }
            Long total = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM public.md_customer c" + where, Long.class, params.toArray());
            List<Object> pageParams = new ArrayList<>(params);
            pageParams.add(s);
            pageParams.add(p * s);
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                    SELECT c.id, c.code, c.name, c.type, c.region, c.credit_limit, c.payment_terms_days,
                           c.contact, c.phone, c.status, c.partner_role, c.terminal_type, c.province_code,
                           c.party_id, c.credit_hold, c.credit_hold_reason, c.created_at, c.updated_at,
                           COALESCE((
                               SELECT SUM(i.amount - i.paid_amount) FROM public.fin_invoice i
                               WHERE i.customer_id = c.id AND i.status NOT IN ('PAID', 'CANCELLED')
                           ), 0) AS credit_used
                    FROM public.md_customer c""" + where + " ORDER BY c.id DESC LIMIT ? OFFSET ?",
                    pageParams.toArray());
            return pageResult(rows, total, p, s);
        });
    }

    public Map<String, Object> listSuppliers(CurrentActor.Actor actor, int page, int size,
                                             String keyword, String status) {
        requireRead(actor);
        int p = Math.max(0, page);
        int s = Math.min(Math.max(1, size), 100);
        String key = "suppliers:" + p + ":" + s + ":" + nvl(keyword) + ":" + nvl(status);
        return cached(key, () -> {
            List<Object> params = new ArrayList<>();
            StringBuilder where = new StringBuilder(" WHERE 1=1");
            if (keyword != null && !keyword.isBlank()) {
                where.append(" AND (lower(code) LIKE ? OR lower(name) LIKE ?)");
                String like = "%" + keyword.trim().toLowerCase(Locale.ROOT) + "%";
                params.add(like);
                params.add(like);
            }
            if (status != null && !status.isBlank()) {
                where.append(" AND status = ?");
                params.add(status.trim().toUpperCase(Locale.ROOT));
            }
            Long total = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM public.md_supplier" + where, Long.class, params.toArray());
            List<Object> pageParams = new ArrayList<>(params);
            pageParams.add(s);
            pageParams.add(p * s);
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT id, code, name, type, contact, phone, rating, status, gsp_cert_no, "
                            + "gsp_expiry_date, qualification_status, created_at, updated_at "
                            + "FROM public.md_supplier" + where + " ORDER BY id DESC LIMIT ? OFFSET ?",
                    pageParams.toArray());
            return pageResult(rows, total, p, s);
        });
    }

    public Map<String, Object> listProducts(CurrentActor.Actor actor, int page, int size,
                                            String keyword, String status) {
        requireRead(actor);
        int p = Math.max(0, page);
        int s = Math.min(Math.max(1, size), 100);
        String key = "products:" + p + ":" + s + ":" + nvl(keyword) + ":" + nvl(status);
        return cached(key, () -> {
            List<Object> params = new ArrayList<>();
            StringBuilder where = new StringBuilder(" WHERE 1=1");
            if (keyword != null && !keyword.isBlank()) {
                where.append(" AND (lower(sku_code) LIKE ? OR lower(name) LIKE ?)");
                String like = "%" + keyword.trim().toLowerCase(Locale.ROOT) + "%";
                params.add(like);
                params.add(like);
            }
            if (status != null && !status.isBlank()) {
                where.append(" AND status = ?");
                params.add(status.trim().toUpperCase(Locale.ROOT));
            }
            Long total = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM sales.product" + where, Long.class, params.toArray());
            List<Object> pageParams = new ArrayList<>(params);
            pageParams.add(s);
            pageParams.add(p * s);
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                    SELECT p.id, p.sku_code, p.name, p.category, p.unit_price, p.cost, p.status,
                           p.generic_name, p.dosage_form, p.specification, p.unit, p.manufacturer,
                           p.shelf_life_months, p.storage_condition, p.therapeutic_area, p.gmp_certified,
                           p.created_at, p.updated_at,
                           (SELECT a.alias_code FROM public.md_product_alias a
                            WHERE a.product_id = p.id AND COALESCE(a.status, 'ACTIVE') = 'ACTIVE'
                            ORDER BY a.id LIMIT 1) AS terminal_alias
                    FROM sales.product p""" + where + " ORDER BY p.id LIMIT ? OFFSET ?",
                    pageParams.toArray());
            return pageResult(rows, total, p, s);
        });
    }

    public Map<String, Object> listTerminalAliases(CurrentActor.Actor actor, int page, int size,
                                                   String keyword) {
        requireRead(actor);
        int p = Math.max(0, page);
        int s = Math.min(Math.max(1, size), 100);
        String key = "terminal-aliases:" + p + ":" + s + ":" + nvl(keyword);
        return cached(key, () -> {
            List<Object> params = new ArrayList<>();
            StringBuilder where = new StringBuilder(" WHERE 1=1");
            if (keyword != null && !keyword.isBlank()) {
                where.append(" AND (lower(a.alias_name) LIKE ? OR lower(c.name) LIKE ?)");
                String like = "%" + keyword.trim().toLowerCase(Locale.ROOT) + "%";
                params.add(like);
                params.add(like);
            }
            Long total = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM public.md_terminal_alias a JOIN public.md_customer c "
                            + "ON c.id = a.partner_id" + where, Long.class, params.toArray());
            List<Object> pageParams = new ArrayList<>(params);
            pageParams.add(s);
            pageParams.add(p * s);
            List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT a.id, a.alias_name, a.partner_id, c.code AS partner_code, c.name AS partner_name, "
                            + "a.source_system, a.alias_type, a.status, a.created_at "
                            + "FROM public.md_terminal_alias a JOIN public.md_customer c ON c.id = a.partner_id"
                            + where + " ORDER BY a.id DESC LIMIT ? OFFSET ?", pageParams.toArray());
            return pageResult(rows, total, p, s);
        });
    }

    public Map<String, Object> resolveTerminal(CurrentActor.Actor actor, String partyIdOrName) {
        requireRead(actor);
        if (partyIdOrName == null || partyIdOrName.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少终端名称或 party_id");
        }
        String key = partyIdOrName.trim();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT c.id, c.code, c.name, c.type, c.region, c.party_id, c.terminal_type,
                       c.credit_limit, c.credit_hold, c.status, 'PARTY_ID' AS match_source
                FROM public.md_customer c WHERE c.party_id = ? LIMIT 1
                """, key);
        if (rows.isEmpty()) {
            rows = jdbcTemplate.queryForList("""
                    SELECT c.id, c.code, c.name, c.type, c.region, c.party_id, c.terminal_type,
                           c.credit_limit, c.credit_hold, c.status, 'ALIAS' AS match_source
                    FROM public.md_terminal_alias a JOIN public.md_customer c ON c.id = a.partner_id
                    WHERE lower(btrim(a.alias_name)) = lower(btrim(?))
                      AND COALESCE(a.status, 'ACTIVE') = 'ACTIVE'
                    ORDER BY a.id LIMIT 1
                    """, key);
        }
        if (rows.isEmpty()) {
            rows = jdbcTemplate.queryForList("""
                    SELECT c.id, c.code, c.name, c.type, c.region, c.party_id, c.terminal_type,
                           c.credit_limit, c.credit_hold, c.status, 'NAME' AS match_source
                    FROM public.md_customer c WHERE lower(btrim(c.name)) = lower(btrim(?)) LIMIT 1
                    """, key);
        }
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到终端主数据映射：" + key);
        }
        Map<String, Object> result = new LinkedHashMap<>(rows.get(0));
        List<Map<String, Object>> productAliases = jdbcTemplate.queryForList("""
                SELECT a.alias_code, a.product_id, p.sku_code, p.name AS product_name
                FROM public.md_product_alias a JOIN sales.product p ON p.id = a.product_id
                WHERE COALESCE(a.status, 'ACTIVE') = 'ACTIVE'
                ORDER BY a.alias_code
                """);
        result.put("productAliases", productAliases);
        return result;
    }

    // ------------------------------------------------------------------ 客户写

    @Transactional
    public Map<String, Object> createCustomer(CurrentActor.Actor actor, Map<String, Object> body) {
        return saveCustomer(actor, null, body);
    }

    @Transactional
    public Map<String, Object> updateCustomer(CurrentActor.Actor actor, long id, Map<String, Object> body) {
        return saveCustomer(actor, id, body);
    }

    private Map<String, Object> saveCustomer(CurrentActor.Actor actor, Long id, Map<String, Object> body) {
        requireWrite(actor);
        String code = str(body.get("code"));
        String name = str(body.get("name"));
        String type = str(body.get("type"));
        if (id == null) {
            if (code == null || name == null || type == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "客户编码、名称、类型不能为空");
            }
        } else if (str(body.get("name")) != null && str(body.get("name")).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "客户名称不能为空");
        }
        BigDecimal creditLimit = decOr(body.get("creditLimit"), decOr(body.get("credit_limit"), BigDecimal.ZERO));
        if (creditLimit.signum() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "信用额度不能为负");
        }
        int terms = intOr(body.get("paymentTermsDays"), intOr(body.get("payment_terms_days"), 30));
        if (terms < 0 || terms > 365) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "账期天数必须在 0-365 之间");
        }
        String status = strOr(body.get("status"), "ACTIVE").toUpperCase(Locale.ROOT);
        if (!Set.of("ACTIVE", "INACTIVE", "FROZEN").contains(status)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "客户状态不合法：" + status);
        }
        String region = str(body.get("region"));
        String contact = str(body.get("contact"));
        String phone = str(body.get("phone"));
        String partnerRole = str(body.get("partnerRole"));
        String terminalType = str(body.get("terminalType"));
        String provinceCode = str(body.get("provinceCode"));
        String partyId = str(body.get("partyId"));
        boolean hold = boolOr(body.get("creditHold"), false);
        String holdReason = str(body.get("creditHoldReason"));

        Long duplicate = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.md_customer
                WHERE id <> COALESCE(?, 0)
                  AND (lower(btrim(code)) = lower(btrim(?))
                       OR lower(btrim(name)) = lower(btrim(?)))
                """, Long.class, id == null ? 0L : id, code == null ? "" : code, name == null ? "" : name);
        if (duplicate != null && duplicate > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "客户编码或名称已存在");
        }
        try {
            if (id == null) {
                id = jdbcTemplate.queryForObject("""
                        INSERT INTO public.md_customer
                        (code, name, type, region, credit_limit, payment_terms_days, contact, phone, status,
                         partner_role, terminal_type, province_code, party_id, credit_hold, credit_hold_reason,
                         created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), now())
                        RETURNING id
                        """, Long.class, code, name, type, region, creditLimit, terms, contact, phone, status,
                        partnerRole, terminalType, provinceCode, partyId, hold, holdReason);
                audit(actor, "MASTER_CUSTOMER_CREATE", id, "创建客户 " + code + " " + name);
            } else {
                int rows = jdbcTemplate.update("""
                        UPDATE public.md_customer SET
                            code = COALESCE(?, code), name = COALESCE(?, name), type = COALESCE(?, type),
                            region = COALESCE(?, region), credit_limit = ?, payment_terms_days = ?,
                            contact = COALESCE(?, contact), phone = COALESCE(?, phone), status = ?,
                            partner_role = COALESCE(?, partner_role), terminal_type = COALESCE(?, terminal_type),
                            province_code = COALESCE(?, province_code), party_id = COALESCE(?, party_id),
                            credit_hold = ?, credit_hold_reason = COALESCE(?, credit_hold_reason),
                            updated_at = now()
                        WHERE id = ?
                        """, code, name, type, region, creditLimit, terms, contact, phone, status,
                        partnerRole, terminalType, provinceCode, partyId, hold, holdReason, id);
                if (rows == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "客户不存在：" + id);
                audit(actor, "MASTER_CUSTOMER_UPDATE", id, "更新客户 id=" + id);
            }
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "客户唯一约束冲突：" + e.getMostSpecificCause().getMessage());
        }
        clearCache();
        return findCustomer(id);
    }

    @Transactional
    public Map<String, Object> importCustomers(CurrentActor.Actor actor, Map<String, Object> body) {
        requireWrite(actor);
        List<Map<String, Object>> items = items(body);
        List<String> errors = validateCustomerItems(items);
        if (!errors.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "批量导入校验失败：" + String.join("；", errors));
        }
        int created = 0;
        int updated = 0;
        for (Map<String, Object> item : items) {
            String code = str(item.get("code"));
            List<Long> ids = jdbcTemplate.queryForList(
                    "SELECT id FROM public.md_customer WHERE lower(btrim(code)) = lower(btrim(?))",
                    Long.class, code);
            if (ids.isEmpty()) {
                saveCustomerImport(actor, null, item);
                created++;
            } else {
                saveCustomerImport(actor, ids.get(0), item);
                updated++;
            }
        }
        clearCache();
        audit(actor, "MASTER_CUSTOMER_IMPORT", "batch", "批量导入客户 created=" + created + ", updated=" + updated);
        return Map.of("created", created, "updated", updated, "total", items.size());
    }

    private void saveCustomerImport(CurrentActor.Actor actor, Long id, Map<String, Object> body) {
        // 复用 create/update 校验；导入不做逐行缓存清理，最后统一清理
        saveCustomerInternal(id, body);
    }

    private void saveCustomerInternal(Long id, Map<String, Object> body) {
        String code = strOr(body.get("code"), null);
        String name = strOr(body.get("name"), null);
        String type = strOr(body.get("type"), "TERMINAL");
        BigDecimal creditLimit = decOr(body.get("creditLimit"), decOr(body.get("credit_limit"), BigDecimal.ZERO));
        int terms = intOr(body.get("paymentTermsDays"), intOr(body.get("payment_terms_days"), 30));
        String status = strOr(body.get("status"), "ACTIVE").toUpperCase(Locale.ROOT);
        String region = str(body.get("region"));
        String contact = str(body.get("contact"));
        String phone = str(body.get("phone"));
        String partnerRole = str(body.get("partnerRole"));
        String terminalType = str(body.get("terminalType"));
        String provinceCode = str(body.get("provinceCode"));
        String partyId = str(body.get("partyId"));
        boolean hold = boolOr(body.get("creditHold"), false);
        String holdReason = str(body.get("creditHoldReason"));
        if (id == null) {
            jdbcTemplate.update("""
                    INSERT INTO public.md_customer
                    (code, name, type, region, credit_limit, payment_terms_days, contact, phone, status,
                     partner_role, terminal_type, province_code, party_id, credit_hold, credit_hold_reason,
                     created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), now())
                    """, code, name, type, region, creditLimit, terms, contact, phone, status,
                    partnerRole, terminalType, provinceCode, partyId, hold, holdReason);
        } else {
            jdbcTemplate.update("""
                    UPDATE public.md_customer SET
                        name = COALESCE(?, name), type = COALESCE(?, type), region = COALESCE(?, region),
                        credit_limit = ?, payment_terms_days = ?, contact = COALESCE(?, contact),
                        phone = COALESCE(?, phone), status = ?, partner_role = COALESCE(?, partner_role),
                        terminal_type = COALESCE(?, terminal_type), province_code = COALESCE(?, province_code),
                        party_id = COALESCE(?, party_id), credit_hold = ?, credit_hold_reason = COALESCE(?, credit_hold_reason),
                        updated_at = now()
                    WHERE id = ?
                    """, name, type, region, creditLimit, terms, contact, phone, status,
                    partnerRole, terminalType, provinceCode, partyId, hold, holdReason, id);
        }
    }

    private List<String> validateCustomerItems(List<Map<String, Object>> items) {
        List<String> errors = new ArrayList<>();
        if (items.isEmpty()) return List.of("导入项不能为空");
        Set<String> codes = new java.util.HashSet<>();
        Set<String> names = new java.util.HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            Map<String, Object> item = items.get(i);
            int row = i + 1;
            String code = str(item.get("code"));
            String name = str(item.get("name"));
            if (code == null || code.isBlank()) errors.add("第" + row + "行缺少客户编码");
            if (name == null || name.isBlank()) errors.add("第" + row + "行缺少客户名称");
            if (code != null && !codes.add(code.trim().toLowerCase(Locale.ROOT))) {
                errors.add("第" + row + "行客户编码在导入批次内重复：" + code);
            }
            if (name != null && !names.add(name.trim().toLowerCase(Locale.ROOT))) {
                errors.add("第" + row + "行客户名称在导入批次内重复：" + name);
            }
            Object limit = item.get("creditLimit") != null ? item.get("creditLimit") : item.get("credit_limit");
            if (limit != null) {
                try {
                    if (new BigDecimal(String.valueOf(limit)).signum() < 0) {
                        errors.add("第" + row + "行信用额度不能为负");
                    }
                } catch (NumberFormatException e) {
                    errors.add("第" + row + "行信用额度格式不正确");
                }
            }
            Object terms = item.get("paymentTermsDays") != null ? item.get("paymentTermsDays") : item.get("payment_terms_days");
            if (terms != null) {
                try {
                    int t = Integer.parseInt(String.valueOf(terms));
                    if (t < 0 || t > 365) errors.add("第" + row + "行账期天数超出 0-365");
                } catch (NumberFormatException e) {
                    errors.add("第" + row + "行账期天数格式不正确");
                }
            }
        }
        return errors;
    }

    // ------------------------------------------------------------------ 供应商写

    @Transactional
    public Map<String, Object> createSupplier(CurrentActor.Actor actor, Map<String, Object> body) {
        return saveSupplier(actor, null, body);
    }

    @Transactional
    public Map<String, Object> updateSupplier(CurrentActor.Actor actor, long id, Map<String, Object> body) {
        return saveSupplier(actor, id, body);
    }

    private Map<String, Object> saveSupplier(CurrentActor.Actor actor, Long id, Map<String, Object> body) {
        requireWrite(actor);
        String code = str(body.get("code"));
        String name = str(body.get("name"));
        String type = str(body.get("type"));
        if (id == null && (code == null || name == null || type == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "供应商编码、名称、类型不能为空");
        }
        BigDecimal rating = decOr(body.get("rating"), new BigDecimal("4.5"));
        if (rating.signum() < 0 || rating.compareTo(BigDecimal.valueOf(5)) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "供应商评分必须在 0-5 之间");
        }
        String status = strOr(body.get("status"), "ACTIVE").toUpperCase(Locale.ROOT);
        Long duplicate = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.md_supplier
                WHERE id <> COALESCE(?, 0)
                  AND (lower(btrim(code)) = lower(btrim(?)) OR lower(btrim(name)) = lower(btrim(?)))
                """, Long.class, id == null ? 0L : id, code == null ? "" : code, name == null ? "" : name);
        if (duplicate != null && duplicate > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "供应商编码或名称已存在");
        }
        try {
            if (id == null) {
                id = jdbcTemplate.queryForObject("""
                        INSERT INTO public.md_supplier (code, name, type, contact, phone, rating, status, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, now(), now()) RETURNING id
                        """, Long.class, code, name, type, str(body.get("contact")),
                        str(body.get("phone")), rating, status);
                audit(actor, "MASTER_SUPPLIER_CREATE", id, "创建供应商 " + code + " " + name);
            } else {
                int rows = jdbcTemplate.update("""
                        UPDATE public.md_supplier SET
                            code = COALESCE(?, code), name = COALESCE(?, name), type = COALESCE(?, type),
                            contact = COALESCE(?, contact), phone = COALESCE(?, phone), rating = ?,
                            status = ?, updated_at = now()
                        WHERE id = ?
                        """, code, name, type, str(body.get("contact")), str(body.get("phone")),
                        rating, status, id);
                if (rows == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "供应商不存在：" + id);
                audit(actor, "MASTER_SUPPLIER_UPDATE", id, "更新供应商 id=" + id);
            }
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "供应商唯一约束冲突：" + e.getMostSpecificCause().getMessage());
        }
        clearCache();
        return findById("public.md_supplier", id);
    }

    @Transactional
    public Map<String, Object> importSuppliers(CurrentActor.Actor actor, Map<String, Object> body) {
        requireWrite(actor);
        List<Map<String, Object>> items = items(body);
        List<String> errors = new ArrayList<>();
        if (items.isEmpty()) errors.add("导入项不能为空");
        Set<String> codes = new java.util.HashSet<>();
        Set<String> names = new java.util.HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            int row = i + 1;
            String code = str(items.get(i).get("code"));
            String name = str(items.get(i).get("name"));
            String type = str(items.get(i).get("type"));
            if (code == null) errors.add("第" + row + "行缺少供应商编码");
            if (name == null) errors.add("第" + row + "行缺少供应商名称");
            if (type == null) errors.add("第" + row + "行缺少供应商类型");
            if (code != null && !codes.add(code.toLowerCase(Locale.ROOT))) errors.add("第" + row + "行编码批次内重复：" + code);
            if (name != null && !names.add(name.toLowerCase(Locale.ROOT))) errors.add("第" + row + "行名称批次内重复：" + name);
        }
        if (!errors.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "批量导入校验失败：" + String.join("；", errors));
        }
        int created = 0;
        int updated = 0;
        for (Map<String, Object> item : items) {
            String code = str(item.get("code"));
            List<Long> ids = jdbcTemplate.queryForList(
                    "SELECT id FROM public.md_supplier WHERE lower(btrim(code)) = lower(btrim(?))", Long.class, code);
            if (ids.isEmpty()) {
                saveSupplier(actor, null, item);
                created++;
            } else {
                saveSupplier(actor, ids.get(0), item);
                updated++;
            }
        }
        clearCache();
        audit(actor, "MASTER_SUPPLIER_IMPORT", "batch", "批量导入供应商 created=" + created + ", updated=" + updated);
        return Map.of("created", created, "updated", updated, "total", items.size());
    }

    // ------------------------------------------------------------------ 产品写

    @Transactional
    public Map<String, Object> createProduct(CurrentActor.Actor actor, Map<String, Object> body) {
        return saveProduct(actor, null, body);
    }

    @Transactional
    public Map<String, Object> updateProduct(CurrentActor.Actor actor, long id, Map<String, Object> body) {
        return saveProduct(actor, id, body);
    }

    private Map<String, Object> saveProduct(CurrentActor.Actor actor, Long id, Map<String, Object> body) {
        requireWrite(actor);
        String sku = strOr(body.get("skuCode"), str(body.get("sku_code")));
        String name = str(body.get("name"));
        String category = strOr(body.get("category"), "常规药品");
        String status = strOr(body.get("status"), "ACTIVE").toUpperCase(Locale.ROOT);
        BigDecimal unitPrice = decOr(body.get("unitPrice"), decOr(body.get("unit_price"), null));
        BigDecimal cost = decOr(body.get("cost"), null);
        if (id == null) {
            if (sku == null || name == null || unitPrice == null || cost == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "产品编码、名称、单价、成本不能为空");
            }
        }
        if (unitPrice != null && unitPrice.signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "产品单价必须大于 0");
        }
        if (cost != null && cost.signum() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "产品成本不能为负");
        }
        Long duplicate = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM sales.product
                WHERE id <> COALESCE(?, 0) AND lower(btrim(sku_code)) = lower(btrim(?))
                """, Long.class, id == null ? 0L : id, sku == null ? "" : sku);
        if (duplicate != null && duplicate > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "产品编码已存在");
        }
        try {
            if (id == null) {
                id = jdbcTemplate.queryForObject("""
                        INSERT INTO sales.product
                        (sku_code, name, category, unit_price, cost, status, generic_name, dosage_form,
                         specification, unit, manufacturer, shelf_life_months, storage_condition,
                         therapeutic_area, gmp_certified, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now(), now()) RETURNING id
                        """, Long.class, sku, name, category, unitPrice, cost, status,
                        str(body.get("genericName")), str(body.get("dosageForm")), str(body.get("specification")),
                        str(body.get("unit")), str(body.get("manufacturer")),
                        body.get("shelfLifeMonths") == null ? null : intOr(body.get("shelfLifeMonths"), 0),
                        str(body.get("storageCondition")), str(body.get("therapeuticArea")),
                        boolOr(body.get("gmpCertified"), true));
                audit(actor, "MASTER_PRODUCT_CREATE", id, "创建产品 " + sku + " " + name);
            } else {
                int rows = jdbcTemplate.update("""
                        UPDATE sales.product SET
                            sku_code = COALESCE(?, sku_code), name = COALESCE(?, name),
                            category = COALESCE(?, category), unit_price = COALESCE(?, unit_price),
                            cost = COALESCE(?, cost), status = ?, generic_name = COALESCE(?, generic_name),
                            dosage_form = COALESCE(?, dosage_form), specification = COALESCE(?, specification),
                            unit = COALESCE(?, unit), manufacturer = COALESCE(?, manufacturer),
                            shelf_life_months = COALESCE(?, shelf_life_months),
                            storage_condition = COALESCE(?, storage_condition),
                            therapeutic_area = COALESCE(?, therapeutic_area), gmp_certified = ?,
                            updated_at = now()
                        WHERE id = ?
                        """, sku, name, category, unitPrice, cost, status,
                        str(body.get("genericName")), str(body.get("dosageForm")), str(body.get("specification")),
                        str(body.get("unit")), str(body.get("manufacturer")),
                        body.get("shelfLifeMonths") == null ? null : intOr(body.get("shelfLifeMonths"), 0),
                        str(body.get("storageCondition")), str(body.get("therapeuticArea")),
                        boolOr(body.get("gmpCertified"), true), id);
                if (rows == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "产品不存在：" + id);
                audit(actor, "MASTER_PRODUCT_UPDATE", id, "更新产品 id=" + id);
            }
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "产品唯一约束冲突：" + e.getMostSpecificCause().getMessage());
        }
        clearCache();
        return findById("sales.product", id);
    }

    @Transactional
    public Map<String, Object> importProducts(CurrentActor.Actor actor, Map<String, Object> body) {
        requireWrite(actor);
        List<Map<String, Object>> items = items(body);
        List<String> errors = new ArrayList<>();
        if (items.isEmpty()) errors.add("导入项不能为空");
        Set<String> skus = new java.util.HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            int row = i + 1;
            Map<String, Object> item = items.get(i);
            String sku = strOr(item.get("skuCode"), str(item.get("sku_code")));
            String name = str(item.get("name"));
            Object price = item.get("unitPrice") != null ? item.get("unitPrice") : item.get("unit_price");
            Object cost = item.get("cost");
            if (sku == null) errors.add("第" + row + "行缺少产品编码");
            if (name == null) errors.add("第" + row + "行缺少产品名称");
            if (price == null) errors.add("第" + row + "行缺少单价");
            if (cost == null) errors.add("第" + row + "行缺少成本");
            if (sku != null && !skus.add(sku.toLowerCase(Locale.ROOT))) errors.add("第" + row + "行产品编码批次内重复：" + sku);
            try {
                if (price != null && new BigDecimal(String.valueOf(price)).signum() <= 0) errors.add("第" + row + "行单价必须大于 0");
                if (cost != null && new BigDecimal(String.valueOf(cost)).signum() < 0) errors.add("第" + row + "行成本不能为负");
            } catch (NumberFormatException e) {
                errors.add("第" + row + "行价格/成本格式不正确");
            }
        }
        if (!errors.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "批量导入校验失败：" + String.join("；", errors));
        }
        int created = 0;
        int updated = 0;
        for (Map<String, Object> item : items) {
            String sku = strOr(item.get("skuCode"), str(item.get("sku_code")));
            List<Long> ids = jdbcTemplate.queryForList(
                    "SELECT id FROM sales.product WHERE lower(btrim(sku_code)) = lower(btrim(?))", Long.class, sku);
            if (ids.isEmpty()) {
                saveProduct(actor, null, item);
                created++;
            } else {
                saveProduct(actor, ids.get(0), item);
                updated++;
            }
        }
        clearCache();
        audit(actor, "MASTER_PRODUCT_IMPORT", "batch", "批量导入产品 created=" + created + ", updated=" + updated);
        return Map.of("created", created, "updated", updated, "total", items.size());
    }

    // ------------------------------------------------------------------ 终端别名 / SKU 别名写

    @Transactional
    public Map<String, Object> upsertTerminalAlias(CurrentActor.Actor actor, Map<String, Object> body) {
        requireWrite(actor);
        String aliasName = strOr(body.get("aliasName"), str(body.get("alias_name")));
        if (aliasName == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "别名名称不能为空");
        }
        Long partnerId = lng(body.get("partnerId"));
        if (partnerId == null) partnerId = lng(body.get("partner_id"));
        if (partnerId == null) {
            String partnerName = strOr(body.get("partnerName"), str(body.get("partner_name")));
            String partnerCode = strOr(body.get("partnerCode"), str(body.get("partner_code")));
            List<Long> ids = partnerName != null
                    ? jdbcTemplate.queryForList("SELECT id FROM public.md_customer WHERE lower(btrim(name)) = lower(btrim(?)) LIMIT 1", Long.class, partnerName)
                    : partnerCode != null
                    ? jdbcTemplate.queryForList("SELECT id FROM public.md_customer WHERE lower(btrim(code)) = lower(btrim(?)) LIMIT 1", Long.class, partnerCode)
                    : List.of();
            if (ids.isEmpty()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "必须指定存在的 partnerId 或客户名称/编码");
            partnerId = ids.get(0);
        }
        Long partnerCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.md_customer WHERE id = ?", Long.class, partnerId);
        if (partnerCount == null || partnerCount == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "关联客户不存在：" + partnerId);
        }
        String status = strOr(body.get("status"), "ACTIVE").toUpperCase(Locale.ROOT);
        List<Long> existing = jdbcTemplate.queryForList("""
                SELECT id FROM public.md_terminal_alias
                WHERE lower(btrim(alias_name)) = lower(btrim(?)) AND COALESCE(status, 'ACTIVE') = 'ACTIVE'
                LIMIT 1
                """, Long.class, aliasName);
        Long id;
        if (existing.isEmpty()) {
            id = jdbcTemplate.queryForObject("""
                    INSERT INTO public.md_terminal_alias (alias_name, partner_id, source_system, alias_type, status, created_at)
                    VALUES (?, ?, ?, ?, ?, now()) RETURNING id
                    """, Long.class, aliasName, partnerId, strOr(body.get("sourceSystem"), "MASTERDATA"),
                    strOr(body.get("aliasType"), "TERMINAL"), status);
        } else {
            id = existing.get(0);
            jdbcTemplate.update("""
                    UPDATE public.md_terminal_alias SET alias_name = ?, partner_id = ?, source_system = ?,
                        alias_type = ?, status = ? WHERE id = ?
                    """, aliasName, partnerId, strOr(body.get("sourceSystem"), "MASTERDATA"),
                    strOr(body.get("aliasType"), "TERMINAL"), status, id);
        }
        clearCache();
        audit(actor, "MASTER_TERMINAL_ALIAS_UPSERT", id, "终端别名 " + aliasName + " -> 客户 " + partnerId);
        return findById("public.md_terminal_alias", id);
    }

    @Transactional
    public Map<String, Object> upsertProductAlias(CurrentActor.Actor actor, Map<String, Object> body) {
        requireWrite(actor);
        String aliasCode = strOr(body.get("aliasCode"), str(body.get("alias_code")));
        if (aliasCode == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "终端 SKU 编码不能为空");
        Long productId = lng(body.get("productId"));
        if (productId == null) productId = lng(body.get("product_id"));
        if (productId == null) {
            String sku = strOr(body.get("skuCode"), str(body.get("sku_code")));
            if (sku != null) {
                List<Long> ids = jdbcTemplate.queryForList(
                        "SELECT id FROM sales.product WHERE lower(btrim(sku_code)) = lower(btrim(?)) LIMIT 1",
                        Long.class, sku);
                if (!ids.isEmpty()) productId = ids.get(0);
            }
        }
        if (productId == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "必须指定存在的 productId 或 skuCode");
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM sales.product WHERE id = ?", Long.class, productId);
        if (count == null || count == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "产品不存在：" + productId);
        String status = strOr(body.get("status"), "ACTIVE").toUpperCase(Locale.ROOT);
        Long id = jdbcTemplate.queryForObject("""
                INSERT INTO public.md_product_alias (alias_code, product_id, source_system, alias_type, status, created_at)
                VALUES (?, ?, ?, ?, ?, now())
                ON CONFLICT (alias_code) DO UPDATE SET
                    product_id = EXCLUDED.product_id, source_system = EXCLUDED.source_system,
                    alias_type = EXCLUDED.alias_type, status = EXCLUDED.status
                RETURNING id
                """, Long.class, aliasCode, productId, strOr(body.get("sourceSystem"), "DDI"),
                strOr(body.get("aliasType"), "TERMINAL_SKU"), status);
        clearCache();
        audit(actor, "MASTER_PRODUCT_ALIAS_UPSERT", id, "终端SKU别名 " + aliasCode + " -> 产品 " + productId);
        return findById("public.md_product_alias", id);
    }

    @Transactional
    public Map<String, Object> importTerminalAliases(CurrentActor.Actor actor, Map<String, Object> body) {
        requireWrite(actor);
        List<Map<String, Object>> items = items(body);
        List<String> errors = new ArrayList<>();
        if (items.isEmpty()) errors.add("导入项不能为空");
        Set<String> aliases = new java.util.HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            Map<String, Object> item = items.get(i);
            int row = i + 1;
            String alias = strOr(item.get("aliasName"), str(item.get("alias_name")));
            if (alias == null) errors.add("第" + row + "行缺少 aliasName");
            if (alias != null && !aliases.add(alias.toLowerCase(Locale.ROOT))) errors.add("第" + row + "行别名批次内重复：" + alias);
            if (lng(item.get("partnerId") == null ? item.get("partner_id") : item.get("partnerId")) == null
                    && strOr(item.get("partnerName"), str(item.get("partner_name"))) == null
                    && strOr(item.get("partnerCode"), str(item.get("partner_code"))) == null) {
                errors.add("第" + row + "行缺少 partnerId/partnerName/partnerCode");
            }
        }
        if (!errors.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "批量导入校验失败：" + String.join("；", errors));
        }
        int count = 0;
        for (Map<String, Object> item : items) {
            upsertTerminalAlias(actor, item);
            count++;
        }
        clearCache();
        return Map.of("upserted", count, "total", items.size());
    }

    @Transactional
    public Map<String, Object> importProductAliases(CurrentActor.Actor actor, Map<String, Object> body) {
        requireWrite(actor);
        List<Map<String, Object>> items = items(body);
        List<String> errors = new ArrayList<>();
        if (items.isEmpty()) errors.add("导入项不能为空");
        Set<String> aliases = new java.util.HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            Map<String, Object> item = items.get(i);
            int row = i + 1;
            String alias = strOr(item.get("aliasCode"), str(item.get("alias_code")));
            if (alias == null) errors.add("第" + row + "行缺少 aliasCode");
            if (alias != null && !aliases.add(alias.toLowerCase(Locale.ROOT))) errors.add("第" + row + "行别名批次内重复：" + alias);
            if (lng(item.get("productId") == null ? item.get("product_id") : item.get("productId")) == null
                    && strOr(item.get("skuCode"), str(item.get("sku_code"))) == null) {
                errors.add("第" + row + "行缺少 productId/skuCode");
            }
        }
        if (!errors.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "批量导入校验失败：" + String.join("；", errors));
        }
        int count = 0;
        for (Map<String, Object> item : items) {
            upsertProductAlias(actor, item);
            count++;
        }
        clearCache();
        return Map.of("upserted", count, "total", items.size());
    }

    // ------------------------------------------------------------------ 内部工具

    private Map<String, Object> findCustomer(Long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, code, name, type, region, credit_limit, payment_terms_days, contact, phone,
                       status, partner_role, terminal_type, province_code, party_id, credit_hold,
                       credit_hold_reason, created_at, updated_at
                FROM public.md_customer WHERE id = ?
                """, id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "客户不存在：" + id);
        return rows.get(0);
    }

    private Map<String, Object> findById(String table, Long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("SELECT * FROM " + table + " WHERE id = ?", id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "主数据不存在：" + table + "#" + id);
        return rows.get(0);
    }

    private void appendCustomerScope(StringBuilder where, List<Object> params, CurrentActor.Actor actor) {
        String role = role(actor);
        if ("SALES_REP".equals(role)) {
            where.append(" AND EXISTS (SELECT 1 FROM sales.customer_assignment a "
                    + "WHERE a.customer_id = c.id AND a.rep_id = ?)");
            params.add(actor.userId() == null ? -1L : actor.userId());
        } else if ("SALES_MANAGER".equals(role)) {
            long regionId = actor.regionId() == null ? -1L : actor.regionId();
            where.append(" AND (EXISTS (SELECT 1 FROM sales.customer_assignment a "
                    + "WHERE a.customer_id = c.id AND a.region_id = ?) "
                    + "OR c.region = (SELECT replace(r.name, '区', '') FROM sales.sales_region r WHERE r.id = ?))");
            params.add(regionId);
            params.add(regionId);
        }
    }

    private Map<String, Object> pageResult(List<Map<String, Object>> rows, Long total, int page, int size) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", rows);
        result.put("total", total == null ? 0 : total);
        result.put("page", page);
        result.put("size", size);
        return result;
    }

    private Map<String, Object> cached(String key, java.util.function.Supplier<Map<String, Object>> loader) {
        long now = System.currentTimeMillis();
        CacheEntry entry = cache.get(key);
        if (entry != null && entry.expiresAt() > now) {
            Map<String, Object> result = new LinkedHashMap<>(entry.value());
            result.put("cached", true);
            return result;
        }
        Map<String, Object> value = loader.get();
        cache.put(key, new CacheEntry(value, now + CACHE_TTL_MS));
        Map<String, Object> result = new LinkedHashMap<>(value);
        result.put("cached", false);
        return result;
    }

    public void clearCache() {
        cache.clear();
    }

    private void requireRead(CurrentActor.Actor actor) {
        if (actor == null || !READ_ROLES.contains(role(actor))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权查看主数据");
        }
    }

    private void requireWrite(CurrentActor.Actor actor) {
        if (actor == null || !WRITE_ROLES.contains(role(actor))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅管理员/管理层可维护主数据");
        }
    }

    private String role(CurrentActor.Actor actor) {
        return actor == null || actor.role() == null ? "" : actor.role().trim().toUpperCase(Locale.ROOT);
    }

    private void audit(CurrentActor.Actor actor, String op, Object id, String message) {
        try {
            auditLogService.logAs(actor.userId(), actor.username(), actor.role(), op,
                    "masterdata", id, message);
        } catch (Exception ignored) {
            // 审计失败不阻断主数据写入；AuditLogService 自身已有兜底
        }
    }

    private List<Map<String, Object>> items(Map<String, Object> body) {
        Object raw = body == null ? null : (body.get("items") != null ? body.get("items") : body.get("rows"));
        if (!(raw instanceof List<?> list)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少 items 数组");
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof Map<?, ?> m)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "items 元素必须是对象");
            }
            Map<String, Object> item = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) item.put(String.valueOf(e.getKey()), e.getValue());
            items.add(item);
        }
        return items;
    }

    private String str(Object o) {
        if (o == null) return null;
        String s = String.valueOf(o).trim();
        return s.isEmpty() ? null : s;
    }

    private String strOr(Object o, String def) {
        String s = str(o);
        return s == null ? def : s;
    }

    private String nvl(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }

    private BigDecimal decOr(Object o, BigDecimal def) {
        if (o == null || String.valueOf(o).isBlank()) return def;
        try {
            return new BigDecimal(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "数值格式不正确：" + o);
        }
    }

    private int intOr(Object o, int def) {
        if (o == null || String.valueOf(o).isBlank()) return def;
        try {
            return new BigDecimal(String.valueOf(o).trim()).intValueExact();
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "整数格式不正确：" + o);
        }
    }

    private Long lng(Object o) {
        if (o == null || String.valueOf(o).isBlank()) return null;
        try {
            return Long.valueOf(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "ID 格式不正确：" + o);
        }
    }

    private boolean boolOr(Object o, boolean def) {
        if (o == null) return def;
        if (o instanceof Boolean b) return b;
        String s = String.valueOf(o).trim().toLowerCase(Locale.ROOT);
        return "true".equals(s) || "1".equals(s) || "yes".equals(s);
    }
}
