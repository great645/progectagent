package com.jiangwei.platform.sales.tob;

import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.finance.CurrentActor;
import com.jiangwei.platform.finance.FinanceReturnService;
import com.jiangwei.platform.supplychain.SupplyChainService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * ToB 销售最小闭环（D6）：
 * 客户创建/编辑 → 信用检查（冻结/超额度拦截）→ 订单创建（价格/数量/库存/信用校验 + 幂等）
 * → 订单状态机（PENDING→CONFIRMED→COMPLETED / CANCELLED）→ 完成时开票/生成出库单
 * → 退货复用 sc.return_order + FinanceReturnService 红字贷项与奖金追回。
 *
 * <p>数据范围：SALES_REP 仅本人订单/客户；SALES_MANAGER 本大区；SALES_DIRECTOR/ADMIN/MANAGEMENT/FINANCE 全量。
 * 所有写操作写审计日志。</p>
 */
@Service
@RequiredArgsConstructor
public class SalesTobService {

    private static final Set<String> READ_ROLES = Set.of(
            "ADMIN", "MANAGEMENT", "FINANCE", "SALES_REP", "SALES_MANAGER", "SALES_DIRECTOR");
    private static final Set<String> CREDIT_ROLES = Set.of("ADMIN", "MANAGEMENT", "FINANCE");
    private static final Set<String> SALES_WRITE_ROLES = Set.of(
            "ADMIN", "MANAGEMENT", "SALES_REP", "SALES_MANAGER", "SALES_DIRECTOR");
    private static final Set<String> CUSTOMER_WRITE_ROLES = Set.of(
            "ADMIN", "MANAGEMENT", "SALES_MANAGER", "SALES_DIRECTOR");

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;
    private final FinanceReturnService financeReturnService;
    private final SupplyChainService supplyChainService;

    // ------------------------------------------------------------------ 客户与信用

    public List<Map<String, Object>> orderProducts(CurrentActor.Actor actor, String keyword) {
        if (actor == null || !SALES_WRITE_ROLES.contains(role(actor))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅下单岗位可查询销售目录");
        }
        String query = keyword == null ? "" : keyword.trim();
        return jdbcTemplate.queryForList("""
                SELECT id, sku_code, name, unit_price FROM sales.product
                WHERE status = 'ACTIVE' AND (strpos(lower(sku_code), lower(?)) > 0
                    OR strpos(lower(name), lower(?)) > 0)
                ORDER BY CASE WHEN sku_code = ? THEN 0 ELSE 1 END, sku_code, id LIMIT 60
                """, query, query, query);
    }

    public Map<String, Object> listCustomers(CurrentActor.Actor actor, int page, int size, String keyword) {
        requireRead(actor);
        int p = Math.max(0, page);
        int s = Math.min(Math.max(1, size), 100);
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if ("SALES_REP".equals(role(actor))) {
            where.append(" AND EXISTS (SELECT 1 FROM sales.customer_assignment a WHERE a.customer_id = c.id AND a.rep_id = ?)");
            params.add(actor.userId() == null ? -1L : actor.userId());
        } else if ("SALES_MANAGER".equals(role(actor))) {
            long rid = actor.regionId() == null ? -1L : actor.regionId();
            where.append(" AND EXISTS (SELECT 1 FROM sales.customer_assignment a WHERE a.customer_id = c.id AND a.region_id = ?)");
            params.add(rid);
        }
        if (keyword != null && !keyword.isBlank()) {
            where.append(" AND (lower(c.code) LIKE ? OR lower(c.name) LIKE ?)");
            String like = "%" + keyword.trim().toLowerCase(Locale.ROOT) + "%";
            params.add(like);
            params.add(like);
        }
        Long total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM public.md_customer c" + where, Long.class, params.toArray());
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(s);
        pageParams.add(p * s);
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT c.id, c.code, c.name, c.type, c.region, c.credit_limit, c.payment_terms_days,
                       c.contact, c.phone, c.status, c.party_id, c.credit_hold, c.credit_hold_reason
                FROM public.md_customer c""" + where + " ORDER BY c.id DESC LIMIT ? OFFSET ?",
                pageParams.toArray());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", rows);
        result.put("total", total == null ? 0 : total);
        result.put("page", p);
        result.put("size", s);
        return result;
    }

    @Transactional
    public Map<String, Object> createCustomer(CurrentActor.Actor actor, Map<String, Object> body) {
        if (actor == null || !CUSTOMER_WRITE_ROLES.contains(role(actor))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅销售经理/销售总监/管理层/管理员可创建客户");
        }
        String code = str(body.get("code"));
        String name = str(body.get("name"));
        String type = strOr(body.get("type"), "TERMINAL");
        if (code == null || name == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "客户编码和名称不能为空");
        }
        String region = str(body.get("region"));
        if ("SALES_MANAGER".equals(role(actor))) {
            String ownRegion = regionName(actor.regionId());
            if (ownRegion == null) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "销售经理未绑定大区");
            }
            if (region == null) region = ownRegion;
            else if (!ownRegion.equals(region) && !ownRegion.replace("区", "").equals(region)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "销售经理只能创建本大区客户");
            }
        }
        BigDecimal creditLimit = decOr(body.get("creditLimit") != null ? body.get("creditLimit") : body.get("credit_limit"),
                BigDecimal.ZERO);
        if (creditLimit.signum() < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "信用额度不能为负");
        int terms = intOr(body.get("paymentTermsDays") != null ? body.get("paymentTermsDays") : body.get("payment_terms_days"), 30);
        if (terms < 0 || terms > 365) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "账期天数必须在 0-365 之间");
        ensureCustomerUnique(null, code, name);
        String partyId = str(body.get("partyId") != null ? body.get("partyId") : body.get("party_id"));
        ensurePartyIdUnique(null, partyId);
        Long id;
        try {
            id = jdbcTemplate.queryForObject("""
                    INSERT INTO public.md_customer
                    (code, name, type, region, credit_limit, payment_terms_days, contact, phone, status,
                     partner_role, terminal_type, province_code, party_id, credit_hold, created_at, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?, ?, FALSE, now(), now())
                    RETURNING id
                    """, Long.class, code, name, type, region, creditLimit, terms,
                    str(body.get("contact")), str(body.get("phone")),
                    strOr(body.get("partnerRole"), "TERMINAL"),
                    strOr(body.get("terminalType"), "OTHER"),
                    str(body.get("provinceCode")), partyId);
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "客户唯一约束冲突");
        }
        syncTerminalAlias(name, id);
        audit(actor, "TOB_CUSTOMER_CREATE", id, "创建 ToB 客户 " + code + " " + name);
        return loadCustomer(id);
    }

    @Transactional
    public Map<String, Object> updateCustomer(CurrentActor.Actor actor, long id, Map<String, Object> body) {
        boolean creditOp = body.containsKey("creditLimit") || body.containsKey("credit_limit")
                || body.containsKey("creditHold") || body.containsKey("credit_hold");
        boolean allowed = actor != null && (CUSTOMER_WRITE_ROLES.contains(role(actor)) || CREDIT_ROLES.contains(role(actor)));
        if (!allowed) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权编辑客户");
        if (creditOp && !CREDIT_ROLES.contains(role(actor))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅财务/管理层/管理员可调整信用额度或冻结状态");
        }
        if ("SALES_REP".equals(role(actor))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "销售代表不可编辑客户主数据");
        }
        Map<String, Object> existing = loadCustomerRow(id);
        String code = str(body.get("code"));
        String name = str(body.get("name"));
        if ((code != null || name != null)) {
            ensureCustomerUnique(id, code == null ? String.valueOf(existing.get("code")) : code,
                    name == null ? String.valueOf(existing.get("name")) : name);
        }
        String partyId = str(body.get("partyId") != null ? body.get("partyId") : body.get("party_id"));
        if (partyId != null) ensurePartyIdUnique(id, partyId);
        BigDecimal creditLimit = body.containsKey("creditLimit") || body.containsKey("credit_limit")
                ? decOr(body.get("creditLimit") != null ? body.get("creditLimit") : body.get("credit_limit"), null) : null;
        if (creditLimit != null && creditLimit.signum() < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "信用额度不能为负");
        Integer terms = body.containsKey("paymentTermsDays") || body.containsKey("payment_terms_days")
                ? intOr(body.get("paymentTermsDays") != null ? body.get("paymentTermsDays") : body.get("payment_terms_days"), 30) : null;
        Boolean hold = body.containsKey("creditHold") || body.containsKey("credit_hold")
                ? boolOr(body.get("creditHold") != null ? body.get("creditHold") : body.get("credit_hold"), false) : null;
        try {
            int rows = jdbcTemplate.update("""
                    UPDATE public.md_customer SET
                        code = COALESCE(?, code), name = COALESCE(?, name), type = COALESCE(?, type),
                        region = COALESCE(?, region), contact = COALESCE(?, contact), phone = COALESCE(?, phone),
                        status = COALESCE(?, status), credit_limit = COALESCE(?, credit_limit),
                        payment_terms_days = COALESCE(?, payment_terms_days), credit_hold = COALESCE(?, credit_hold),
                        credit_hold_reason = COALESCE(?, credit_hold_reason), updated_at = now()
                    WHERE id = ?
                    """, code, name, str(body.get("type")), str(body.get("region")),
                    str(body.get("contact")), str(body.get("phone")), str(body.get("status")),
                    creditLimit, terms, hold, str(body.get("creditHoldReason")), id);
            if (rows == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "客户不存在：" + id);
        } catch (DataIntegrityViolationException e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "客户唯一约束冲突");
        }
        audit(actor, "TOB_CUSTOMER_UPDATE", id, "编辑 ToB 客户 id=" + id);
        String effectiveName = name == null ? str(existing.get("name")) : name;
        if (effectiveName != null) syncTerminalAlias(effectiveName, id);
        return loadCustomer(id);
    }

    public Map<String, Object> creditCheck(CurrentActor.Actor actor, long customerId) {
        requireRead(actor);
        Map<String, Object> customer = loadCustomerRow(customerId);
        requireCustomerVisible(actor, customer);
        return creditView(customer, null);
    }

    @Transactional
    public Map<String, Object> setCreditHold(CurrentActor.Actor actor, long customerId, boolean hold, String reason) {
        if (actor == null || !CREDIT_ROLES.contains(role(actor))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅财务/管理层/管理员可冻结或解冻客户信用");
        }
        Map<String, Object> customer = loadCustomerRow(customerId);
        if (hold && (reason == null || reason.isBlank())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "冻结客户必须填写原因");
        }
        int rows = jdbcTemplate.update("""
                UPDATE public.md_customer SET credit_hold = ?, credit_hold_reason = ?, updated_at = now()
                WHERE id = ?
                """, hold, hold ? reason.trim() : null, customerId);
        if (rows == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "客户不存在：" + customerId);
        audit(actor, hold ? "TOB_CREDIT_HOLD" : "TOB_CREDIT_RELEASE", customerId,
                (hold ? "冻结客户信用：" : "解除客户信用冻结：") + customer.get("name")
                        + (reason == null ? "" : "，原因：" + reason));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("customerId", customerId);
        result.put("creditHold", hold);
        result.put("reason", hold ? reason : null);
        return result;
    }

    // ------------------------------------------------------------------ 销售订单

    public Map<String, Object> listOrders(CurrentActor.Actor actor, int page, int size, String status, Long customerId) {
        requireRead(actor);
        int p = Math.max(0, page);
        int s = Math.min(Math.max(1, size), 100);
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if ("SALES_REP".equals(role(actor))) {
            where.append(" AND o.rep_id = ?");
            params.add(actor.userId() == null ? -1L : actor.userId());
        } else if ("SALES_MANAGER".equals(role(actor))) {
            where.append(" AND o.region_id = ?");
            params.add(actor.regionId() == null ? -1L : actor.regionId());
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND o.status = ?");
            params.add(status.trim().toUpperCase(Locale.ROOT));
        }
        if (customerId != null) {
            where.append(" AND o.customer_id = ?");
            params.add(customerId);
        }
        Long total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sales.sales_order o" + where, Long.class, params.toArray());
        List<Object> pageParams = new ArrayList<>(params);
        pageParams.add(s);
        pageParams.add(p * s);
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT o.id, o.order_no, o.customer_id, COALESCE(c.name, o.customer_name) AS customer_name,
                       o.product_id, p.name AS product_name, o.rep_id, o.region_id, o.quantity,
                       o.unit_price, o.amount, o.cost, o.profit, o.status, o.order_date,
                       o.idempotency_key, o.invoice_id, o.data_source, o.created_at, o.updated_at,
                       i.invoice_no, i.status AS invoice_status
                FROM sales.sales_order o
                LEFT JOIN public.md_customer c ON c.id = o.customer_id
                LEFT JOIN sales.product p ON p.id = o.product_id
                LEFT JOIN public.fin_invoice i ON i.sales_order_id = o.id AND i.invoice_type = 'AR'
                """ + where + " ORDER BY o.id DESC LIMIT ? OFFSET ?", pageParams.toArray());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", rows);
        result.put("total", total == null ? 0 : total);
        result.put("page", p);
        result.put("size", s);
        return result;
    }

    public Map<String, Object> getOrder(CurrentActor.Actor actor, long id) {
        requireRead(actor);
        Map<String, Object> order = loadOrderRow(id);
        requireOrderVisible(actor, order);
        Map<String, Object> result = new LinkedHashMap<>(order);
        List<Map<String, Object>> invoices = jdbcTemplate.queryForList("""
                SELECT id, invoice_no, amount, paid_amount, status, issue_date, due_date, invoice_type
                FROM public.fin_invoice WHERE sales_order_id = ? ORDER BY id
                """, id);
        List<Map<String, Object>> returns = jdbcTemplate.queryForList("""
                SELECT r.id, r.return_no, r.quantity, r.reason, r.status, r.finance_status,
                       r.refund_amount, r.created_at
                FROM sc.return_order r
                LEFT JOIN sc.outbound_delivery d ON d.id = r.original_delivery_id
                WHERE d.sales_order_id = ? ORDER BY r.id
                """, id);
        result.put("invoices", invoices);
        result.put("returns", returns);
        return result;
    }

    @Transactional
    public Map<String, Object> createOrder(CurrentActor.Actor actor, Map<String, Object> body, String headerIdempotencyKey) {
        if (actor == null || !SALES_WRITE_ROLES.contains(role(actor))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅销售角色/管理层/管理员可创建销售订单");
        }
        Long customerId = lng(body.get("customerId") != null ? body.get("customerId") : body.get("customer_id"));
        Long productId = lng(body.get("productId") != null ? body.get("productId") : body.get("product_id"));
        Integer quantity = intOrNullable(body.get("quantity"));
        if (customerId == null || productId == null || quantity == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "customerId、productId、quantity 不能为空");
        }
        if (quantity <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "订单数量必须大于 0");

        Map<String, Object> customer = loadCustomerRow(customerId);
        requireCustomerVisible(actor, customer);
        if (isCustomerFrozen(customer)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "客户已冻结，禁止下单" + (customer.get("credit_hold_reason") == null ? "" : "：" + customer.get("credit_hold_reason")));
        }

        Long repId = resolveOrderRep(actor, body);
        Long regionId = resolveOrderRegion(actor, repId, body);

        Map<String, Object> product = loadProductRow(productId);
        if (!"ACTIVE".equalsIgnoreCase(String.valueOf(product.get("status")))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "产品已停用，不能下单");
        }
        BigDecimal listPrice = dec(product.get("unit_price"));
        BigDecimal unitPrice = body.get("unitPrice") != null || body.get("unit_price") != null
                ? decOr(body.get("unitPrice") != null ? body.get("unitPrice") : body.get("unit_price"), null)
                : listPrice;
        if (unitPrice == null || unitPrice.signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "订单单价必须大于 0");
        }
        if (unitPrice.compareTo(listPrice) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "订单单价不能高于产品目录价：" + listPrice);
        }
        BigDecimal amount = unitPrice.multiply(BigDecimal.valueOf(quantity)).setScale(2, RoundingMode.HALF_UP);
        BigDecimal cost = dec(product.get("cost")).multiply(BigDecimal.valueOf(quantity)).setScale(2, RoundingMode.HALF_UP);
        BigDecimal profit = amount.subtract(cost).setScale(2, RoundingMode.HALF_UP);

        long stock = availableStock(productId);
        if (stock < quantity) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "库存不足：可用 " + stock + "，需要 " + quantity);
        }

        BigDecimal limit = dec(customer.get("credit_limit"));
        BigDecimal used = usedCredit(customerId, null);
        if (used.add(amount).compareTo(limit) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "超出信用额度：额度 " + limit + "，已占用 " + used + "，本单 " + amount);
        }

        String idem = strOr(body.get("idempotencyKey") != null ? body.get("idempotencyKey")
                : body.get("idempotency_key"), headerIdempotencyKey);
        if (idem != null) {
            List<Map<String, Object>> existing = jdbcTemplate.queryForList(
                    "SELECT * FROM sales.sales_order WHERE idempotency_key = ?", idem);
            if (!existing.isEmpty()) {
                Map<String, Object> order = existing.get(0);
                if (!sameOrderRequest(order, customerId, productId, quantity, amount)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "幂等键已被其他订单内容占用");
                }
                Map<String, Object> replay = new LinkedHashMap<>(order);
                replay.put("idempotent", true);
                return replay;
            }
        }
        String orderNo = str(body.get("orderNo") != null ? body.get("orderNo") : body.get("order_no"));
        if (orderNo == null) {
            orderNo = "SO-" + LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE) + "-"
                    + UUID.randomUUID().toString().substring(0, 8).toUpperCase(Locale.ROOT);
        }
        Long dup = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sales.sales_order WHERE order_no = ?", Long.class, orderNo);
        if (dup != null && dup > 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "订单号已存在：" + orderNo);
        String customerName = String.valueOf(customer.get("name"));
        try {
            jdbcTemplate.update("""
                    INSERT INTO sales.sales_order
                    (order_no, rep_id, product_id, region_id, customer_name, customer_id, quantity,
                     unit_price, amount, cost, profit, status, order_date, created_at, updated_at,
                     idempotency_key, credit_checked_at, data_source)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', CURRENT_DATE, now(), now(), ?, now(), 'TOB')
                    """, orderNo, repId, productId, regionId, customerName, customerId, quantity,
                    unitPrice, amount, cost, profit, idem);
        } catch (DataIntegrityViolationException e) {
            if (idem != null) {
                List<Map<String, Object>> existing = jdbcTemplate.queryForList(
                        "SELECT * FROM sales.sales_order WHERE idempotency_key = ?", idem);
                if (!existing.isEmpty()) {
                    Map<String, Object> replay = new LinkedHashMap<>(existing.get(0));
                    replay.put("idempotent", true);
                    return replay;
                }
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "订单唯一约束冲突");
        }
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM sales.sales_order WHERE order_no = ?", Long.class, orderNo);
        audit(actor, "TOB_ORDER_CREATE", id,
                "创建订单 " + orderNo + "，客户 " + customerId + "，产品 " + productId
                        + "，数量 " + quantity + "，金额 " + amount);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("orderNo", orderNo);
        result.put("customerId", customerId);
        result.put("customerName", customerName);
        result.put("productId", productId);
        result.put("repId", repId);
        result.put("regionId", regionId);
        result.put("quantity", quantity);
        result.put("unitPrice", unitPrice);
        result.put("amount", amount);
        result.put("cost", cost);
        result.put("profit", profit);
        result.put("status", "PENDING");
        result.put("idempotencyKey", idem);
        result.put("idempotent", false);
        return result;
    }

    @Transactional
    public Map<String, Object> transitionOrder(CurrentActor.Actor actor, long id, String targetStatus, String note) {
        if (actor == null || !(SALES_WRITE_ROLES.contains(role(actor)) || "FINANCE".equals(role(actor)))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权变更订单状态");
        }
        String target = targetStatus == null ? "" : targetStatus.trim().toUpperCase(Locale.ROOT);
        if ("REFUNDED".equals(target)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "退货请使用 /orders/{id}/returns 接口");
        }
        if (!Set.of("CONFIRMED", "COMPLETED", "CANCELLED").contains(target)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "不支持的订单目标状态：" + target);
        }
        if ("FINANCE".equals(role(actor)) && !"CANCELLED".equals(target)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "财务仅可取消未完成订单或执行退货");
        }
        Map<String, Object> order = loadOrderRow(id);
        requireOrderVisible(actor, order);
        String current = String.valueOf(order.get("status")).toUpperCase(Locale.ROOT);
        boolean allowed = switch (target) {
            case "CONFIRMED" -> "PENDING".equals(current);
            case "COMPLETED" -> "CONFIRMED".equals(current);
            case "CANCELLED" -> "PENDING".equals(current) || "CONFIRMED".equals(current);
            default -> false;
        };
        if (!allowed) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "订单状态不允许从 " + current + " 变更为 " + target);
        }
        Long customerId = order.get("customer_id") == null ? null : ((Number) order.get("customer_id")).longValue();
        BigDecimal amount = dec(order.get("amount"));
        long orderId = ((Number) order.get("id")).longValue();
        long productId = ((Number) order.get("product_id")).longValue();
        int quantity = ((Number) order.get("quantity")).intValue();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", orderId);
        result.put("orderNo", order.get("order_no"));
        result.put("fromStatus", current);

        if ("CONFIRMED".equals(target)) {
            if (customerId == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "订单缺少客户主数据，无法确认");
            Map<String, Object> customer = loadCustomerRow(customerId);
            if (isCustomerFrozen(customer)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "客户已冻结，禁止确认订单");
            }
            BigDecimal limit = dec(customer.get("credit_limit"));
            BigDecimal used = usedCredit(customerId, orderId);
            if (used.add(amount).compareTo(limit) > 0) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "确认订单触发信用额度拦截：额度 " + limit + "，已占用 " + used + "，本单 " + amount);
            }
            if (availableStock(productId) < quantity) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "确认订单时库存不足");
            }
            int rows = jdbcTemplate.update("""
                    UPDATE sales.sales_order SET status = 'CONFIRMED', credit_checked_at = now(),
                        transition_note = ?, updated_at = now()
                    WHERE id = ? AND status = ?
                    """, note, orderId, current);
            if (rows == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "订单状态已变化，请刷新后重试");
            audit(actor, "TOB_ORDER_CONFIRM", orderId, "确认订单 " + order.get("order_no"));
            result.put("status", "CONFIRMED");
            return result;
        }
        if ("CANCELLED".equals(target)) {
            int rows = jdbcTemplate.update("""
                    UPDATE sales.sales_order SET status = 'CANCELLED', transition_note = ?, updated_at = now()
                    WHERE id = ? AND status = ?
                    """, note, orderId, current);
            if (rows == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "订单状态已变化，请刷新后重试");
            audit(actor, "TOB_ORDER_CANCEL", orderId, "取消订单 " + order.get("order_no")
                    + (note == null ? "" : "，原因：" + note));
            result.put("status", "CANCELLED");
            return result;
        }

        // COMPLETED：先复用供应链 FEFO 分配（扣库存/写批次/追溯），再开票并关联出库单
        if (customerId == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "订单缺少客户主数据，无法完成开票");
        Map<String, Object> allocation = supplyChainService.allocateFefo(orderId);
        if (allocation == null || allocation.get("id") == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "FEFO 出库分配未返回出库单，订单不能完成");
        }
        Long deliveryId = ((Number) allocation.get("id")).longValue();
        int rows = jdbcTemplate.update("""
                UPDATE sales.sales_order SET status = 'COMPLETED', transition_note = ?, updated_at = now()
                WHERE id = ? AND status = ?
                """, note, orderId, current);
        if (rows == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "订单状态已变化，请刷新后重试");
        Map<String, Object> customer = loadCustomerRow(customerId);
        int terms = intOr(customer.get("payment_terms_days"), 30);
        String orderNo = String.valueOf(order.get("order_no"));
        List<Map<String, Object>> existingInvoice = jdbcTemplate.queryForList("""
                SELECT id, invoice_no FROM public.fin_invoice
                WHERE sales_order_id = ? AND invoice_type = 'AR' ORDER BY id LIMIT 1
                """, orderId);
        Long invoiceId;
        String invoiceNo;
        if (!existingInvoice.isEmpty()) {
            invoiceId = ((Number) existingInvoice.get(0).get("id")).longValue();
            invoiceNo = String.valueOf(existingInvoice.get(0).get("invoice_no"));
        } else {
            invoiceNo = "INV-" + orderNo;
            BigDecimal cost = dec(order.get("cost"));
            Long repId = order.get("rep_id") == null ? null : ((Number) order.get("rep_id")).longValue();
            Long regionId = order.get("region_id") == null ? null : ((Number) order.get("region_id")).longValue();
            invoiceId = jdbcTemplate.queryForObject("""
                    INSERT INTO public.fin_invoice
                    (invoice_no, customer_id, drug_id, amount, tax_amount, issue_date, due_date, paid_amount,
                     status, cost_amount, sales_order_id, rep_id, region_id, profit_center_id, invoice_type)
                    VALUES (?, ?, ?, ?, 0, CURRENT_DATE, CURRENT_DATE + CAST(? AS INTEGER), 0,
                            'ISSUED', ?, ?, ?, ?, ?, 'AR')
                    RETURNING id
                    """, Long.class, invoiceNo, customerId, productId, amount, terms, cost,
                    orderId, repId, regionId, regionId);
        }
        jdbcTemplate.update("UPDATE sc.outbound_delivery SET invoice_id = ? WHERE id = ?", invoiceId, deliveryId);
        jdbcTemplate.update("UPDATE public.fin_invoice SET outbound_delivery_id = ? WHERE id = ?", deliveryId, invoiceId);
        jdbcTemplate.update("UPDATE sales.sales_order SET invoice_id = ?, updated_at = now() WHERE id = ?", invoiceId, orderId);
        audit(actor, "TOB_ORDER_COMPLETE", orderId,
                "完成订单 " + orderNo + "，生成/关联发票 " + invoiceNo + "，出库单 id=" + deliveryId);
        result.put("status", "COMPLETED");
        result.put("invoiceId", invoiceId);
        result.put("invoiceNo", invoiceNo);
        result.put("deliveryId", deliveryId);
        return result;
    }

    @Transactional
    public Map<String, Object> returnOrder(CurrentActor.Actor actor, long id, Map<String, Object> body) {
        if (actor == null || !(CREDIT_ROLES.contains(role(actor)) || Set.of("SALES_MANAGER", "SALES_DIRECTOR").contains(role(actor)))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅管理层/财务/销售经理/销售总监可发起退货");
        }
        Map<String, Object> order = loadOrderRowForUpdate(id);
        requireOrderVisible(actor, order);
        String current = String.valueOf(order.get("status")).toUpperCase(Locale.ROOT);
        if (!"COMPLETED".equals(current)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "仅已完成订单可退货，当前状态：" + current);
        }
        Long customerId = order.get("customer_id") == null ? null : ((Number) order.get("customer_id")).longValue();
        if (customerId == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "订单缺少客户主数据，无法生成退货与红字贷项");
        }
        int orderQty = ((Number) order.get("quantity")).intValue();
        Integer qty = intOrNullable(body == null ? null : body.get("quantity"));
        int returnQty = qty == null ? orderQty : qty;
        if (returnQty <= 0 || returnQty > orderQty) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "退货数量必须在 1 到订单数量之间");
        }
        String reason = strOr(body == null ? null : body.get("reason"), "销售退货");
        // 先以当前状态做 CAS 锁单，防止并发/重复退货生成多张红字贷项
        int rows = jdbcTemplate.update("""
                UPDATE sales.sales_order SET status = 'REFUNDED', transition_note = ?, updated_at = now()
                WHERE id = ? AND status = 'COMPLETED'
                """, reason, id);
        if (rows == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "订单状态已变化，请刷新后重试");
        BigDecimal refundAmount = dec(order.get("unit_price")).multiply(BigDecimal.valueOf(returnQty))
                .setScale(2, RoundingMode.HALF_UP);
        List<Long> deliveries = jdbcTemplate.queryForList(
                "SELECT id FROM sc.outbound_delivery WHERE sales_order_id = ? ORDER BY id DESC LIMIT 1",
                Long.class, id);
        Long deliveryId = deliveries.isEmpty() ? null : deliveries.get(0);
        String returnNo = "RET-" + order.get("order_no") + "-"
                + UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT);
        Long returnId = jdbcTemplate.queryForObject("""
                INSERT INTO sc.return_order
                (return_no, original_delivery_id, terminal, product_id, quantity, reason, status,
                 return_type, refund_amount, finance_status, created_by, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, 'RESTOCKED', 'SALES_RETURN', ?, 'PENDING', ?, now(), now())
                RETURNING id
                """, Long.class, returnNo, deliveryId, order.get("customer_name"),
                ((Number) order.get("product_id")).longValue(), returnQty, reason, refundAmount, actor.name());
        Map<String, Object> reversal = financeReturnService.reverseReturn(returnId,
                Map.of("reason", reason, "refundAmount", refundAmount, "financeStatus", "REVERSED"));
        audit(actor, "TOB_ORDER_RETURN", id,
                "退货订单 " + order.get("order_no") + "，数量 " + returnQty + "，金额 " + refundAmount
                        + "，退货单 " + returnNo);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("orderId", id);
        result.put("orderNo", order.get("order_no"));
        result.put("status", "REFUNDED");
        result.put("returnId", returnId);
        result.put("returnNo", returnNo);
        result.put("quantity", returnQty);
        result.put("refundAmount", refundAmount);
        result.put("finance", reversal);
        return result;
    }

    public Map<String, Object> listReturns(CurrentActor.Actor actor, Long orderId) {
        requireRead(actor);
        List<Object> params = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        if ("SALES_REP".equals(role(actor))) {
            where.append(" AND o.rep_id = ?");
            params.add(actor.userId() == null ? -1L : actor.userId());
        } else if ("SALES_MANAGER".equals(role(actor))) {
            where.append(" AND o.region_id = ?");
            params.add(actor.regionId() == null ? -1L : actor.regionId());
        }
        if (orderId != null) {
            where.append(" AND o.id = ?");
            params.add(orderId);
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT r.id, r.return_no, r.original_delivery_id, r.terminal, r.product_id, r.quantity,
                       r.reason, r.status, r.finance_status, r.refund_amount, r.finance_reference,
                       r.created_at, d.sales_order_id, o.order_no
                FROM sc.return_order r
                LEFT JOIN sc.outbound_delivery d ON d.id = r.original_delivery_id
                LEFT JOIN sales.sales_order o ON o.id = d.sales_order_id
                """ + where + " ORDER BY r.id DESC LIMIT 200", params.toArray());
        return Map.of("items", rows, "total", rows.size());
    }

    // ------------------------------------------------------------------ 计算与数据范围

    private Map<String, Object> creditView(Map<String, Object> customer, Long excludeOrderId) {
        long customerId = ((Number) customer.get("id")).longValue();
        BigDecimal limit = dec(customer.get("credit_limit"));
        BigDecimal used = usedCredit(customerId, excludeOrderId);
        BigDecimal available = limit.subtract(used).max(BigDecimal.ZERO);
        boolean frozen = isCustomerFrozen(customer);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("customerId", customerId);
        result.put("customerCode", customer.get("code"));
        result.put("customerName", customer.get("name"));
        result.put("status", customer.get("status"));
        result.put("creditLimit", limit);
        result.put("usedCredit", used);
        result.put("availableCredit", available);
        result.put("frozen", frozen);
        result.put("creditHold", boolOr(customer.get("credit_hold"), false));
        result.put("creditHoldReason", customer.get("credit_hold_reason"));
        result.put("overLimit", used.compareTo(limit) > 0);
        result.put("canCreateOrder", !frozen && available.signum() > 0);
        return result;
    }

    private BigDecimal usedCredit(long customerId, Long excludeOrderId) {
        BigDecimal invoiceOpen = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(amount - paid_amount), 0) FROM public.fin_invoice
                WHERE customer_id = ? AND status NOT IN ('PAID', 'CANCELLED')
                """, BigDecimal.class, customerId);
        BigDecimal openOrders = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(amount), 0) FROM sales.sales_order
                WHERE customer_id = ? AND status IN ('PENDING', 'CONFIRMED') AND id <> ?
                """, BigDecimal.class, customerId, excludeOrderId == null ? -1L : excludeOrderId);
        BigDecimal creditNotes = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(amount), 0) FROM fin.credit_note
                WHERE customer_id = ? AND status = 'ISSUED'
                """, BigDecimal.class, customerId);
        return dec(invoiceOpen).add(dec(openOrders)).subtract(dec(creditNotes)).max(BigDecimal.ZERO);
    }

    private long availableStock(long productId) {
        Long stock = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(quantity - COALESCE(locked_qty, 0)), 0)
                FROM public.sc_inventory
                WHERE drug_id = ?
                  AND COALESCE(quality_status, 'AVAILABLE') IN ('AVAILABLE', 'NEAR_EXPIRY')
                  AND COALESCE(status, 'AVAILABLE') IN ('AVAILABLE', 'NEAR_EXPIRY')
                """, Long.class, productId);
        return stock == null ? 0L : stock;
    }

    private Map<String, Object> loadCustomer(long id) {
        return loadCustomerRow(id);
    }

    private Map<String, Object> loadCustomerRow(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM public.md_customer WHERE id = ?", id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "客户不存在：" + id);
        return rows.get(0);
    }

    private Map<String, Object> loadProductRow(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT id, sku_code, name, unit_price, cost, status FROM sales.product WHERE id = ?", id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "产品不存在：" + id);
        return rows.get(0);
    }

    private Map<String, Object> loadOrderRow(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM sales.sales_order WHERE id = ?", id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "订单不存在：" + id);
        return rows.get(0);
    }

    private Map<String, Object> loadOrderRowForUpdate(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM sales.sales_order WHERE id = ? FOR UPDATE", id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "订单不存在：" + id);
        return rows.get(0);
    }

    private void ensureCustomerUnique(Long excludeId, String code, String name) {
        Long dup = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.md_customer
                WHERE id <> COALESCE(?, 0)
                  AND (lower(btrim(code)) = lower(btrim(?)) OR lower(btrim(name)) = lower(btrim(?)))
                """, Long.class, excludeId == null ? 0L : excludeId, code == null ? "" : code, name == null ? "" : name);
        if (dup != null && dup > 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "客户编码或名称已存在");
    }

    private void ensurePartyIdUnique(Long excludeId, String partyId) {
        if (partyId == null) return;
        Long dup = jdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM public.md_customer
                WHERE id <> COALESCE(?, 0) AND party_id = ?
                """, Long.class, excludeId == null ? 0L : excludeId, partyId);
        if (dup != null && dup > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "终端 party_id 已被其他客户占用：" + partyId);
        }
    }

    /** 让终端报告/两票制可通过客户名称匹配到 ToB 客户；已有有效别名时不覆盖。 */
    private void syncTerminalAlias(String aliasName, long customerId) {
        if (aliasName == null || aliasName.isBlank()) return;
        try {
            jdbcTemplate.update("""
                    INSERT INTO public.md_terminal_alias (alias_name, partner_id, source_system, alias_type, status, created_at)
                    SELECT ?, ?, 'TOB', 'TERMINAL', 'ACTIVE', now()
                    WHERE NOT EXISTS (
                        SELECT 1 FROM public.md_terminal_alias
                        WHERE lower(btrim(alias_name)) = lower(btrim(?))
                          AND COALESCE(status, 'ACTIVE') = 'ACTIVE'
                    )
                    """, aliasName.trim(), customerId, aliasName.trim());
        } catch (DataIntegrityViolationException ignored) {
            // 并发下别名已被占用时不影响客户主档写入
        }
    }

    private void requireRead(CurrentActor.Actor actor) {
        if (actor == null || !READ_ROLES.contains(role(actor))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权查看 ToB 销售数据");
        }
    }

    private void requireCustomerVisible(CurrentActor.Actor actor, Map<String, Object> customer) {
        String role = role(actor);
        if (!"SALES_REP".equals(role) && !"SALES_MANAGER".equals(role)) return;
        long customerId = ((Number) customer.get("id")).longValue();
        Long cnt;
        if ("SALES_REP".equals(role)) {
            cnt = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM sales.customer_assignment
                    WHERE customer_id = ? AND rep_id = ?
                    """, Long.class, customerId, actor.userId() == null ? -1L : actor.userId());
        } else {
            cnt = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*) FROM sales.customer_assignment
                    WHERE customer_id = ? AND region_id = ?
                    """, Long.class, customerId, actor.regionId() == null ? -1L : actor.regionId());
        }
        if (cnt == null || cnt == 0) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权访问该客户");
        }
    }

    private void requireOrderVisible(CurrentActor.Actor actor, Map<String, Object> order) {
        String role = role(actor);
        if ("SALES_REP".equals(role)) {
            Long repId = order.get("rep_id") == null ? null : ((Number) order.get("rep_id")).longValue();
            if (repId == null || actor.userId() == null || !repId.equals(actor.userId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "销售代表只能访问本人订单");
            }
        } else if ("SALES_MANAGER".equals(role)) {
            Long regionId = order.get("region_id") == null ? null : ((Number) order.get("region_id")).longValue();
            if (regionId == null || actor.regionId() == null || !regionId.equals(actor.regionId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "销售经理只能访问本大区订单");
            }
        }
    }

    private Long resolveOrderRep(CurrentActor.Actor actor, Map<String, Object> body) {
        Long requested = lng(body.get("repId") != null ? body.get("repId") : body.get("rep_id"));
        String role = role(actor);
        if ("SALES_REP".equals(role)) {
            if (actor.userId() == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "销售代表账号未绑定用户");
            if (requested != null && !requested.equals(actor.userId())) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "销售代表只能为本人创建订单");
            }
            return actor.userId();
        }
        if ("SALES_MANAGER".equals(role)) {
            Long repId = requested != null ? requested : actor.userId();
            if (repId == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少销售代表 repId");
            List<Long> regions = jdbcTemplate.queryForList(
                    "SELECT region_id FROM public.sys_user WHERE id = ?", Long.class, repId);
            if (regions.isEmpty() || actor.regionId() == null || !actor.regionId().equals(regions.get(0))) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "销售经理只能为本大区销售代表创建订单");
            }
            return repId;
        }
        Long repId = requested != null ? requested : actor.userId();
        if (repId == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "缺少销售代表 repId");
        return repId;
    }

    private Long resolveOrderRegion(CurrentActor.Actor actor, Long repId, Map<String, Object> body) {
        if ("SALES_MANAGER".equals(role(actor))) {
            if (actor.regionId() == null) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "销售经理未绑定大区");
            return actor.regionId();
        }
        Long requested = lng(body.get("regionId") != null ? body.get("regionId") : body.get("region_id"));
        List<Long> regions = jdbcTemplate.queryForList(
                "SELECT region_id FROM public.sys_user WHERE id = ?", Long.class, repId);
        if (requested != null) return requested;
        if (!regions.isEmpty() && regions.get(0) != null) return regions.get(0);
        if (actor.regionId() != null) return actor.regionId();
        return 1L;
    }

    private String regionName(Long regionId) {
        if (regionId == null) return null;
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT name FROM sales.sales_region WHERE id = ?", regionId);
        return rows.isEmpty() || rows.get(0).get("name") == null ? null : String.valueOf(rows.get(0).get("name"));
    }

    private boolean isCustomerFrozen(Map<String, Object> customer) {
        if (boolOr(customer.get("credit_hold"), false)) return true;
        Object status = customer.get("status");
        return status != null && !"ACTIVE".equalsIgnoreCase(String.valueOf(status).trim());
    }

    private boolean sameOrderRequest(Map<String, Object> order, Long customerId, Long productId,
                                     int quantity, BigDecimal amount) {
        Long existingCustomer = order.get("customer_id") == null ? null : ((Number) order.get("customer_id")).longValue();
        Long existingProduct = order.get("product_id") == null ? null : ((Number) order.get("product_id")).longValue();
        Integer existingQty = order.get("quantity") == null ? null : ((Number) order.get("quantity")).intValue();
        BigDecimal existingAmount = dec(order.get("amount"));
        return customerId.equals(existingCustomer) && productId.equals(existingProduct)
                && quantity == (existingQty == null ? Integer.MIN_VALUE : existingQty)
                && amount.compareTo(existingAmount) == 0;
    }

    private void audit(CurrentActor.Actor actor, String op, Object id, String message) {
        try {
            auditLogService.logAs(actor.userId(), actor.username(), actor.role(), op, "sales.tob", id, message);
        } catch (Exception ignored) {
            // 审计失败不阻断业务；AuditLogService 自身具备兜底
        }
    }

    private String role(CurrentActor.Actor actor) {
        return actor == null || actor.role() == null ? "" : actor.role().trim().toUpperCase(Locale.ROOT);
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

    private BigDecimal dec(Object o) {
        if (o == null || String.valueOf(o).isBlank()) return BigDecimal.ZERO;
        try {
            return new BigDecimal(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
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

    private Integer intOrNullable(Object o) {
        if (o == null || String.valueOf(o).isBlank()) return null;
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
