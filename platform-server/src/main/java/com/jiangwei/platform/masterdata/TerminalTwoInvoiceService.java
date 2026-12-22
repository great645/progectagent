package com.jiangwei.platform.masterdata;

import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.finance.CurrentActor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 两票制核验与预警复核服务。
 *
 * <p>核验以“终端类型 + 终端所属省份政策 + 实际发票链 + 主数据豁免”为准，不按一级商/二级商称呼硬判。
 * 证据不足返回 DATA_GAP，禁止默认不限层数或直接判三票；仅风险/证据缺口记录允许人工复核。</p>
 */
@Service
public class TerminalTwoInvoiceService {

    /** 可执行复核/工单处置的角色：管理员、管理层、财务、销售总监、供应链。 */
    public static final Set<String> REVIEW_ROLES = Set.of(
            "ADMIN", "MANAGEMENT", "FINANCE", "SALES_DIRECTOR", "SUPPLY_CHAIN");

    /** 可读取两票制核验数据的角色（不包含 HR/DEPT_MANAGER/MEMBER 等无关角色）。 */
    public static final Set<String> READ_ROLES = Set.of(
            "ADMIN", "MANAGEMENT", "FINANCE", "SUPPLY_CHAIN",
            "SALES_DIRECTOR", "SALES_MANAGER", "SALES_REP");

    public static final Set<String> REVIEW_TARGET_STATUSES = Set.of(
            "CONFIRMED_RISK", "FALSE_POSITIVE", "EXTERNAL_EVENT", "NEED_EVIDENCE");

    public static final Set<String> ASSIGNEE_ROLES = Set.of(
            "SALES", "COMPLIANCE", "FINANCE", "SUPPLY_CHAIN", "MANAGEMENT", "ADMIN");

    private static final Set<String> SYNTHETIC_SOURCES = Set.of("SEED", "DEMO", "SEED_DEMO");

    private static final Map<String, String> PROVINCE_CODES = Map.ofEntries(
            Map.entry("北京市", "BJ"), Map.entry("天津市", "TJ"), Map.entry("上海市", "SH"),
            Map.entry("重庆市", "CQ"), Map.entry("河北省", "HE"), Map.entry("山西省", "SX"),
            Map.entry("辽宁省", "LN"), Map.entry("吉林省", "JL"), Map.entry("黑龙江省", "HL"),
            Map.entry("江苏省", "JS"), Map.entry("浙江省", "ZJ"), Map.entry("安徽省", "AH"),
            Map.entry("福建省", "FJ"), Map.entry("江西省", "JX"), Map.entry("山东省", "SD"),
            Map.entry("河南省", "HA"), Map.entry("湖北省", "HB"), Map.entry("湖南省", "HN"),
            Map.entry("广东省", "GD"), Map.entry("海南省", "HI"), Map.entry("四川省", "SC"),
            Map.entry("贵州省", "GZ"), Map.entry("云南省", "YN"), Map.entry("陕西省", "SN"),
            Map.entry("甘肃省", "GS"), Map.entry("青海省", "QH"), Map.entry("台湾省", "TW"),
            Map.entry("内蒙古自治区", "NM"), Map.entry("广西壮族自治区", "GX"),
            Map.entry("西藏自治区", "XZ"), Map.entry("宁夏回族自治区", "NX"),
            Map.entry("新疆维吾尔自治区", "XJ"));

    private static final Set<String> REGION_NAMES = Set.of(
            "华东", "华南", "华北", "华中", "西南", "西北", "东北");

    private final JdbcTemplate jdbcTemplate;
    private final AuditLogService auditLogService;

    public TerminalTwoInvoiceService(JdbcTemplate jdbcTemplate, AuditLogService auditLogService) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditLogService = auditLogService;
    }

    public static boolean canReviewRole(String role) {
        return role != null && REVIEW_ROLES.contains(role.trim().toUpperCase(Locale.ROOT));
    }

    public static boolean canReadRole(String role) {
        return role != null && READ_ROLES.contains(role.trim().toUpperCase(Locale.ROOT));
    }

    public List<Map<String, Object>> list() {
        List<Map<String, Object>> records = jdbcTemplate.queryForList("""
                SELECT id, batch_ym, level, terminal, product, cur_qty, upstreams, trigger,
                       review_status, review_note, reviewed_by, reviewed_at, review_version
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
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM public.terminal_warning_record WHERE id = ?", id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "两票制预警记录不存在：" + id);
        }
        return evaluate(rows.get(0));
    }

    @Transactional
    public Map<String, Object> review(long id, String status, String note, String assigneeRole) {
        return review(id, status, note, assigneeRole, null, CurrentActor.current());
    }

    @Transactional
    public Map<String, Object> review(long id, String status, String note, String assigneeRole, String assigneeName) {
        return review(id, status, note, assigneeRole, assigneeName, CurrentActor.current());
    }

    /**
     * 复核状态机：UNREVIEWED -> CONFIRMED_RISK / FALSE_POSITIVE / EXTERNAL_EVENT / NEED_EVIDENCE。
     * 已复核记录不可直接回退，只能由 ADMIN 通过 {@link #reopen(long, String, CurrentActor.Actor)} 重开。
     */
    @Transactional
    public Map<String, Object> review(long id, String status, String note, String assigneeRole,
                                      String assigneeName, CurrentActor.Actor actor) {
        requireReviewRole(actor);
        String target = normalizeTargetStatus(status);
        String trimmedNote = validateNote(note);
        String role = normalizeAssigneeRole(assigneeRole);
        String requestedAssignee = trimToNull(assigneeName);
        if (requestedAssignee != null && requestedAssignee.length() > 50) {
            throw unprocessable("被指派人名称不能超过 50 个字符");
        }
        if (needsDisposalTicket(target)) {
            if (role.isBlank()) {
                if ("CONFIRMED_RISK".equals(target)) {
                    throw unprocessable("确认风险必须指定处置工单的被指派人角色");
                }
                role = "SALES";
            }
        }

        Map<String, Object> record = loadWarning(id);
        String beforeStatus = text(record.get("review_status"));
        if (beforeStatus.isBlank()) beforeStatus = "UNREVIEWED";
        if (!"UNREVIEWED".equals(beforeStatus)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "当前复核状态为 " + beforeStatus + "，不可直接覆写；如需重新复核请由管理员重开");
        }

        Map<String, Object> evaluated = evaluate(record);
        String verdict = text(evaluated.get("verdict"));
        boolean actionable = Boolean.TRUE.equals(evaluated.get("actionable"));
        if (!actionable || "COMPLIANT".equals(verdict)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "仅可适用且非合规的风险记录允许复核，当前结论为 " + verdict);
        }

        String reviewer = reviewerName(actor);
        int updated = jdbcTemplate.update("""
                UPDATE public.terminal_warning_record
                SET review_status = ?, review_note = ?, reviewed_by = ?, reviewed_at = now(),
                    review_version = COALESCE(review_version, 0) + 1
                WHERE id = ? AND COALESCE(review_status, 'UNREVIEWED') = 'UNREVIEWED'
                """, target, trimmedNote, reviewer, id);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "复核状态已被其他操作更新，请刷新后重试");
        }

        if (needsDisposalTicket(target)) {
            ensureOpenTicket(id, role, requestedAssignee, trimmedNote, actor);
        }

        writeHistory(id, null, "REVIEW", beforeStatus, target, verdict, trimmedNote, actor);
        String audit = "复核两票制预警 before={review_status=" + beforeStatus + ",verdict=" + verdict
                + "} after={review_status=" + target + ",verdict=" + verdict + "} operator="
                + reviewer + " note=" + trimmedNote;
        auditLogService.log("TWO_INVOICE_REVIEW", "terminal_warning_record", id, audit);
        return evaluateById(id);
    }

    /** 管理员重开已复核记录：回到 UNREVIEWED，同时关闭该预警的 OPEN 处置工单。 */
    @Transactional
    public Map<String, Object> reopen(long id, String note, CurrentActor.Actor actor) {
        if (actor == null || !actor.hasRole("ADMIN")) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅管理员可重开两票制复核");
        }
        String trimmedNote = validateNote(note);
        Map<String, Object> record = loadWarning(id);
        String beforeStatus = text(record.get("review_status"));
        if (beforeStatus.isBlank() || "UNREVIEWED".equals(beforeStatus)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "当前记录尚未复核，无需重开");
        }
        int updated = jdbcTemplate.update("""
                UPDATE public.terminal_warning_record
                SET review_status = 'UNREVIEWED', review_note = NULL, reviewed_by = NULL,
                    reviewed_at = NULL, review_version = COALESCE(review_version, 0) + 1
                WHERE id = ? AND review_status = ?
                """, id, beforeStatus);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "复核状态已被其他操作更新，请刷新后重试");
        }
        jdbcTemplate.update("""
                UPDATE tw.disposal_ticket
                SET status = 'CLOSED', closed_at = now(), closed_by = ?, close_reason = ?,
                    updated_by = ?, updated_at = now()
                WHERE warning_id = ? AND status = 'OPEN'
                """, reviewerName(actor), "管理员重开复核：" + trimmedNote, reviewerName(actor), id);
        writeHistory(id, null, "REOPEN", beforeStatus, "UNREVIEWED", null, trimmedNote, actor);
        auditLogService.log("TWO_INVOICE_REOPEN", "terminal_warning_record", id,
                "重开两票制复核 before={review_status=" + beforeStatus + "} after={review_status=UNREVIEWED}"
                        + " operator=" + reviewerName(actor) + " note=" + trimmedNote);
        return evaluateById(id);
    }

    public List<Map<String, Object>> tickets(Long warningId) {
        if (warningId == null) {
            return jdbcTemplate.queryForList("""
                    SELECT id, warning_id, assignee_role, assignee_name, assignee_source,
                           status, note, created_by, created_at, updated_by, updated_at,
                           closed_by, closed_at, close_reason
                    FROM tw.disposal_ticket ORDER BY id DESC
                    """);
        }
        return jdbcTemplate.queryForList("""
                SELECT id, warning_id, assignee_role, assignee_name, assignee_source,
                       status, note, created_by, created_at, updated_by, updated_at,
                       closed_by, closed_at, close_reason
                FROM tw.disposal_ticket WHERE warning_id = ? ORDER BY id DESC
                """, warningId);
    }

    /** 关闭处置工单：仅 OPEN -> CLOSED，0 行更新返回 409，不存在返回 404。 */
    @Transactional
    public Map<String, Object> closeTicket(long ticketId, String note, CurrentActor.Actor actor) {
        requireReviewRole(actor);
        if (note == null || note.isBlank()) throw unprocessable("请填写处置结果和关闭依据，缺证请联系接收人补充");
        String trimmedNote = note.trim();
        if (trimmedNote.length() > 500) {
            throw unprocessable("复核/处置说明不能超过 500 个字符");
        }
        Map<String, Object> ticket = loadTicket(ticketId);
        String before = text(ticket.get("status"));
        if (!"OPEN".equals(before)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "仅 OPEN 工单可关闭，当前状态：" + before);
        }
        int updated = jdbcTemplate.update("""
                UPDATE tw.disposal_ticket
                SET status = 'CLOSED', closed_at = now(), closed_by = ?, close_reason = ?,
                    updated_by = ?, updated_at = now()
                WHERE id = ? AND status = 'OPEN'
                """, reviewerName(actor), trimmedNote, reviewerName(actor), ticketId);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "工单状态已变化，请刷新后重试");
        }
        long warningId = number(ticket.get("warning_id"));
        writeHistory(warningId, ticketId, "TICKET_CLOSE", before, "CLOSED", null, trimmedNote, actor);
        auditLogService.log("TWO_INVOICE_TICKET_CLOSE", "tw.disposal_ticket", ticketId,
                "关闭两票制处置工单 before={status=OPEN} after={status=CLOSED} operator="
                        + reviewerName(actor) + " note=" + trimmedNote);
        return loadTicket(ticketId);
    }

    /** 转派处置工单：仅 OPEN 工单可转派，新指派角色必须在白名单内。 */
    @Transactional
    public Map<String, Object> transferTicket(long ticketId, String assigneeRole, String assigneeName,
                                              String note, CurrentActor.Actor actor) {
        requireReviewRole(actor);
        String role = normalizeAssigneeRole(assigneeRole);
        if (role.isBlank()) {
            throw unprocessable("转派必须指定被指派人角色");
        }
        String name = trimToNull(assigneeName);
        if (name == null) {
            throw unprocessable("转派必须指定真实被指派人姓名");
        }
        if (name.length() > 50) {
            throw unprocessable("被指派人名称不能超过 50 个字符");
        }
        String trimmedNote = trimToNull(note);
        if (trimmedNote != null && trimmedNote.length() > 500) {
            throw unprocessable("处置说明不能超过 500 个字符");
        }
        Map<String, Object> ticket = loadTicket(ticketId);
        String before = text(ticket.get("status"));
        if (!"OPEN".equals(before)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "仅 OPEN 工单可转派，当前状态：" + before);
        }
        String oldRole = text(ticket.get("assignee_role"));
        String oldName = text(ticket.get("assignee_name"));
        int updated = jdbcTemplate.update("""
                UPDATE tw.disposal_ticket
                SET assignee_role = ?, assignee_name = ?, assignee_source = 'ASSIGNED',
                    updated_by = ?, updated_at = now(),
                    note = CASE WHEN ? = '' THEN note ELSE ? END
                WHERE id = ? AND status = 'OPEN'
                """, role, name, reviewerName(actor), trimmedNote == null ? "" : trimmedNote,
                trimmedNote == null ? "" : trimmedNote, ticketId);
        if (updated == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "工单状态已变化，请刷新后重试");
        }
        long warningId = number(ticket.get("warning_id"));
        String historyNote = "assignee " + oldRole + "/" + oldName + " -> " + role + "/" + name
                + (trimmedNote == null ? "" : "；" + trimmedNote);
        writeHistory(warningId, ticketId, "TICKET_TRANSFER", before, before, null,
                truncate(historyNote, 500), actor);
        auditLogService.log("TWO_INVOICE_TICKET_TRANSFER", "tw.disposal_ticket", ticketId,
                "转派两票制处置工单 before={assignee=" + oldRole + "/" + oldName
                        + "} after={assignee=" + role + "/" + name + "} operator="
                        + reviewerName(actor));
        return loadTicket(ticketId);
    }

    // ------------------------------------------------------------------ 核验规则

    private Map<String, Object> evaluate(Map<String, Object> r) {
        String terminal = text(r.get("terminal"));
        String product = text(r.get("product"));
        String batch = text(r.get("batch_ym"));

        Map<String, Object> profile = profile(terminal);
        String profileSource = profile.isEmpty() ? "NAME_HEURISTIC" : text(profile.get("_source"));
        if (profileSource.isBlank()) profileSource = "CUSTOMER_MASTER";
        String terminalType = text(profile.get("terminal_type"));
        if (terminalType.isBlank()) terminalType = heuristicType(terminal);
        String province = resolveProvince(terminal, profile);

        List<Map<String, Object>> chain = jdbcTemplate.queryForList("""
                SELECT id, invoice_no, invoice_from, invoice_to, invoice_date, amount,
                       invoice_type, evidence_source
                FROM tw.invoice_chain
                WHERE batch_ym = ? AND terminal = ? AND product = ?
                ORDER BY invoice_date, id
                """, batch, terminal, product);

        ChainStats stats = analyseChain(chain, terminal, profile);
        Map<String, Object> policy = Map.of();
        boolean publicHospital = "PUBLIC_HOSPITAL".equals(terminalType);
        boolean exempt = bool(profile.get("two_invoice_exempt"));
        String exemptReason = text(profile.get("exempt_reason")).trim();

        String verdict;
        String reason;
        boolean exemptionApplied = false;
        String exemptionBasis = null;
        boolean policyFound = false;
        Integer maxLayers = null;
        String policyProvince = null;
        String legalBasis = null;
        List<String> layerExemptions = new ArrayList<>();

        if (exempt) {
            if (!exemptReason.isBlank()) {
                verdict = "NOT_APPLICABLE";
                exemptionApplied = true;
                exemptionBasis = exemptReason;
                reason = "客户主数据标记两票制豁免（依据：" + exemptReason + "）；保留发票链供授权/窜货核验。";
                legalBasis = exemptReason;
            } else {
                verdict = "DATA_GAP";
                reason = "客户主数据标记 two_invoice_exempt=true，但 exempt_reason 为空，豁免依据不完整，转人工复核。";
                legalBasis = "客户主数据豁免依据缺失";
            }
        } else if (!publicHospital) {
            verdict = "NOT_APPLICABLE";
            reason = "终端类型为 " + terminalType + "，不套用公立医院两票制硬规则；保留发票链供授权/窜货核验。";
        } else if (chain.isEmpty()) {
            verdict = "DATA_GAP";
            reason = "缺少发票链证据：未找到该终端/产品的发票号、开票主体或受票主体，转人工核验。";
        } else {
            policy = policy(terminalType, province);
            policyFound = !policy.isEmpty();
            if (!policyFound) {
                verdict = "DATA_GAP";
                reason = "未找到适用于省份 " + (province.isBlank() ? "（未解析）" : province)
                        + "、终端类型 " + terminalType + " 的生效两票制政策，禁止按不限层数默认合规，转人工复核。";
                legalBasis = "政策缺失，待补录";
            } else {
                maxLayers = intOrNull(policy.get("max_invoice_layers"));
                policyProvince = text(policy.get("province_code"));
                legalBasis = text(policy.get("legal_basis"));
                if (maxLayers == null || maxLayers < 0) {
                    verdict = "DATA_GAP";
                    reason = "政策未配置有效的 max_invoice_layers，转人工复核。";
                } else if (!stats.valid) {
                    verdict = "DATA_GAP";
                    reason = "发票链证据不完整或不连续：" + String.join("；", stats.issues) + "，转人工核验。";
                } else if (stats.salesDistinct < 2) {
                    verdict = "DATA_GAP";
                    reason = "公立医院购销发票仅 " + stats.salesDistinct + " 层（少于最低 2 层证据要求），"
                            + "无法证明完整两票链，转人工补证。";
                } else {
                    // 生产企业关联公司 / 进口总代理：仅当政策允许时，进入该类主体的发票不计层；
                    // 由该类主体开出的发票仍作为生产企业一票正常计数。
                    long mfrExempt = bool(policy.get("allow_manufacturer_affiliate"))
                            ? stats.invoiceToManufacturerAffiliate : 0;
                    long importExempt = bool(policy.get("allow_import_agent"))
                            ? stats.invoiceToImportAgent : 0;
                    stats.exemptedManufacturer = mfrExempt;
                    stats.exemptedImportAgent = importExempt;
                    stats.salesCountedAfterExemption = Math.max(0,
                            stats.salesDistinct - mfrExempt - importExempt);
                    // 3PL：政策不允许无票委托配送时，物流记录计入销售发票层级
                    long logisticsCounted = bool(policy.get("allow_3pl_no_invoice")) ? 0 : stats.logisticsDistinct;
                    // 集团内部调拨：政策不允许时计入层级；允许时受 max_internal_invoices 限制
                    long internalCounted = bool(policy.get("allow_group_internal_transfer")) ? 0 : stats.internalDistinct;
                    long effective = stats.salesCountedAfterExemption
                            + logisticsCounted + internalCounted;

                    if (bool(policy.get("allow_group_internal_transfer"))
                            && stats.internalDistinct > 0) {
                        Integer maxInternal = intOrNull(policy.get("max_internal_invoices"));
                        if (maxInternal == null || stats.internalDistinct > maxInternal) {
                            stats.policyViolations.add("集团内部调拨 " + stats.internalDistinct
                                    + " 条，超过政策允许上限 " + (maxInternal == null ? "未配置" : maxInternal) + " 条");
                        } else {
                            layerExemptions.add("集团内部调拨 " + stats.internalDistinct
                                    + " 条不计销售发票层级（政策允许，上限 " + maxInternal + " 条）");
                        }
                    } else if (!bool(policy.get("allow_group_internal_transfer")) && stats.internalDistinct > 0) {
                        layerExemptions.add("政策不允许集团内部调拨免票，内部调拨 " + stats.internalDistinct + " 条计入层级");
                    }
                    if (stats.exemptedManufacturer > 0) {
                        layerExemptions.add("生产企业关联公司开票 " + stats.exemptedManufacturer + " 条按政策不计层级");
                    }
                    if (stats.exemptedImportAgent > 0) {
                        layerExemptions.add("进口总代理开票 " + stats.exemptedImportAgent + " 条按政策不计层级");
                    }
                    if (stats.logisticsDistinct > 0 && logisticsCounted > 0) {
                        layerExemptions.add("政策不允许无票委托配送，物流 " + stats.logisticsDistinct + " 条计入层级");
                    }
                    if (stats.logisticsDistinct > 0 && logisticsCounted == 0) {
                        layerExemptions.add("委托配送/3PL " + stats.logisticsDistinct + " 条不计销售发票层级");
                    }

                    if (!stats.policyViolations.isEmpty()) {
                        verdict = "EXCEEDED";
                        reason = "公立医院政策上限 " + maxLayers + " 票，实际有效购销发票 " + effective
                                + " 层；" + String.join("；", stats.policyViolations) + "。";
                    } else if (effective > maxLayers) {
                        verdict = "EXCEEDED";
                        reason = "公立医院政策上限 " + maxLayers + " 票，实际有效购销发票 " + effective
                                + " 层（按发票号去重后 " + stats.salesDistinct + " 层销售发票），且未发现有效豁免证据。";
                    } else {
                        verdict = "COMPLIANT";
                        reason = "公立医院政策上限 " + maxLayers + " 票，实际有效购销发票 " + effective
                                + " 层（按发票号去重后 " + stats.salesDistinct + " 层销售发票）"
                                + (layerExemptions.isEmpty() ? "" : "；" + String.join("；", layerExemptions)) + "。";
                    }
                    if (!layerExemptions.isEmpty() && "EXCEEDED".equals(verdict)) {
                        reason += "豁免/扣减说明：" + String.join("；", layerExemptions) + "。";
                    }
                }
            }
        }

        if ("NOT_APPLICABLE".equals(verdict) && !exempt) {
            legalBasis = null;
        }

        String confidence;
        String evidenceWarning;
        if (stats.sources.isEmpty() || stats.syntheticOnly) {
            confidence = "LOW";
            evidenceWarning = "发票链证据全部来自演示种子（SEED/DEMO），尚未与财务发票/出库单核验，置信度低。";
        } else if (stats.syntheticOnly || stats.hasSynthetic) {
            confidence = "MEDIUM";
            evidenceWarning = "发票链含演示种子证据，已与真实来源证据混合，建议补充财务发票/出库核验。";
        } else {
            confidence = "HIGH";
            evidenceWarning = null;
        }
        if (evidenceWarning != null && (publicHospital || "DATA_GAP".equals(verdict))) {
            reason = reason + " 证据提示：" + evidenceWarning;
        }

        Map<String, Object> out = new LinkedHashMap<>(r);
        out.put("terminal_type", terminalType);
        out.put("profile_source", profileSource);
        out.put("province_code", !province.isBlank() ? province
                : (policyProvince != null && !policyProvince.isBlank() ? policyProvince : null));
        out.put("terminal_province_code", province.isBlank() ? null : province);
        out.put("policy_found", policyFound);
        out.put("policy_province_code", policyProvince);
        out.put("max_invoice_layers", maxLayers);
        out.put("sales_layers", stats.salesDistinct);
        out.put("sales_layers_distinct", stats.salesDistinct);
        out.put("effective_layers", stats.salesCountedAfterExemption
                + (policyFound && !bool(policy.get("allow_3pl_no_invoice")) ? stats.logisticsDistinct : 0)
                + (policyFound && !bool(policy.get("allow_group_internal_transfer")) ? stats.internalDistinct : 0));
        out.put("logistics_layers", stats.logisticsDistinct);
        out.put("internal_layers", stats.internalDistinct);
        out.put("chain_continuous", stats.chainContinuous);
        out.put("chain_issues", stats.issues);
        out.put("duplicate_invoice_rows", stats.duplicateRows);
        out.put("evidence_confidence", confidence);
        out.put("evidence_sources", new ArrayList<>(stats.sources));
        out.put("synthetic_evidence", stats.syntheticOnly || stats.hasSynthetic);
        out.put("evidence_warning", evidenceWarning);
        out.put("exemption_applied", exemptionApplied);
        out.put("exemption_basis", exemptionBasis);
        out.put("layer_exemptions", layerExemptions);
        out.put("verdict", verdict);
        out.put("verdict_reason", reason);
        out.put("legal_basis", legalBasis);
        out.put("invoice_chain", stats.displayChain);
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

    /**
     * 终端档案解析：优先 md_terminal_alias 别名 -> md_customer，再按客户名称精确匹配兜底。
     */
    private Map<String, Object> profile(String terminal) {
        if (terminal == null || terminal.isBlank()) return Map.of();
        List<Map<String, Object>> aliasRows = jdbcTemplate.queryForList("""
                SELECT c.id, c.name, c.partner_role, c.terminal_type, c.billing_role,
                       c.parent_partner_id, c.province_code, c.region,
                       c.two_invoice_exempt, c.exempt_reason, 'ALIAS' AS _source
                FROM public.md_terminal_alias a
                JOIN public.md_customer c ON c.id = a.partner_id
                WHERE a.alias_name = ? AND COALESCE(a.status, 'ACTIVE') = 'ACTIVE'
                ORDER BY a.id LIMIT 1
                """, terminal);
        if (!aliasRows.isEmpty()) return aliasRows.get(0);

        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, name, partner_role, terminal_type, billing_role, parent_partner_id,
                       province_code, region, two_invoice_exempt, exempt_reason, 'NAME' AS _source
                FROM public.md_customer WHERE name = ? LIMIT 1
                """, terminal);
        return rows.isEmpty() ? Map.of() : rows.get(0);
    }

    /** 省份解析：客户主数据 -> 流向终端排名 -> 空（由 DEFAULT 政策兜底，但仍需政策存在）。 */
    private String resolveProvince(String terminal, Map<String, Object> profile) {
        String p = normalizeProvince(text(profile.get("province_code")));
        if (!p.isBlank()) return p;
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT province FROM public.terminal_rank
                WHERE terminal = ? AND province IS NOT NULL
                ORDER BY batch_ym DESC, id DESC
                """, terminal);
        for (Map<String, Object> row : rows) {
            String code = normalizeProvince(text(row.get("province")));
            if (!code.isBlank()) return code;
        }
        return "";
    }

    private String normalizeProvince(String raw) {
        if (raw == null) return "";
        String v = raw.trim();
        if (v.isEmpty() || REGION_NAMES.contains(v)) return "";
        String mapped = PROVINCE_CODES.get(v);
        if (mapped != null) return mapped;
        return v.toUpperCase(Locale.ROOT);
    }

    /**
     * 政策匹配：必须按终端类型 + 省份匹配（省份优先，DEFAULT 兜底），且存在生效日期区间。
     * 没有命中返回空 Map，绝不默认 99 层合规。
     */
    private Map<String, Object> policy(String terminalType, String provinceCode) {
        String province = provinceCode == null ? "" : provinceCode.trim();
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT province_code, terminal_type, max_invoice_layers, allow_3pl_no_invoice,
                       allow_group_internal_transfer, allow_manufacturer_affiliate,
                       allow_import_agent, max_internal_invoices, effective_from, legal_basis
                FROM tw.two_invoice_policy
                WHERE terminal_type = ? AND drug_category = 'ALL'
                  AND (province_code = ? OR province_code = 'DEFAULT')
                  AND effective_from <= CURRENT_DATE
                  AND (effective_to IS NULL OR effective_to >= CURRENT_DATE)
                ORDER BY CASE WHEN province_code = ? THEN 0 ELSE 1 END, effective_from DESC
                LIMIT 1
                """, terminalType, province, province);
        return rows.isEmpty() ? Map.of() : rows.get(0);
    }

    private ChainStats analyseChain(List<Map<String, Object>> chain, String terminal,
                                    Map<String, Object> profile) {
        ChainStats stats = new ChainStats();
        Set<String> mfrAffiliates = flagNames("is_manufacturer_affiliate");
        Set<String> importAgents = flagNames("is_import_agent");

        Map<String, Map<String, Object>> salesByNo = new LinkedHashMap<>();
        Map<String, Map<String, Object>> logisticsByNo = new LinkedHashMap<>();
        Map<String, Map<String, Object>> internalByNo = new LinkedHashMap<>();
        Map<String, Map<String, Object>> display = new LinkedHashMap<>();
        int totalRows = 0;
        for (Map<String, Object> row : chain) {
            totalRows++;
            String type = text(row.get("invoice_type"));
            if (type.isBlank()) type = "SALES_INVOICE";
            String no = text(row.get("invoice_no")).trim();
            String source = text(row.get("evidence_source")).trim().toUpperCase(Locale.ROOT);
            if (source.isBlank()) source = "UNKNOWN";
            stats.sources.add(source);
            if (SYNTHETIC_SOURCES.contains(source)) stats.hasSynthetic = true;
            else stats.hasReal = true;

            String key = no.isBlank() ? "ID:" + text(row.get("id")) : no;
            if (no.isBlank()) {
                stats.issues.add("存在缺少发票号的证据记录");
                stats.valid = false;
            }
            String dedupeKey = type + "::" + key;
            if (display.containsKey(dedupeKey)) {
                stats.duplicateRows++;
                continue;
            }
            Map<String, Object> copy = new LinkedHashMap<>(row);
            copy.put("invoice_type", type);
            display.put(dedupeKey, copy);
            switch (type) {
                case "SALES_INVOICE" -> salesByNo.putIfAbsent(key, copy);
                case "LOGISTICS_ONLY" -> logisticsByNo.putIfAbsent(key, copy);
                case "INTERNAL_TRANSFER" -> internalByNo.putIfAbsent(key, copy);
                default -> { }
            }
        }
        stats.syntheticOnly = stats.hasSynthetic && !stats.hasReal;
        stats.salesDistinct = salesByNo.size();
        stats.logisticsDistinct = logisticsByNo.size();
        stats.internalDistinct = internalByNo.size();
        stats.salesCountedAfterExemption = stats.salesDistinct;

        // 记录进入生产企业关联公司/进口总代理的发票数量，由政策标志决定是否扣减层级。
        for (Map<String, Object> sale : salesByNo.values()) {
            String to = text(sale.get("invoice_to")).trim();
            if (!to.isEmpty() && mfrAffiliates.contains(to)) stats.invoiceToManufacturerAffiliate++;
            if (!to.isEmpty() && importAgents.contains(to)) stats.invoiceToImportAgent++;
        }

        // 主体链连续性：按日期/ID 串起所有非物流凭证（销售发票 + 内部调拨），
        // 要求上一凭证的受票方等于下一凭证的开票方，且最终受票方为终端（或其主数据名称）。
        List<Map<String, Object>> edges = new ArrayList<>();
        for (Map<String, Object> row : display.values()) {
            String type = text(row.get("invoice_type"));
            if (type.isBlank()) type = "SALES_INVOICE";
            if (!"LOGISTICS_ONLY".equals(type)) edges.add(row);
        }
        edges.sort((a, b) -> {
            int c = text(a.get("invoice_date")).compareTo(text(b.get("invoice_date")));
            if (c != 0) return c;
            return Long.compare(number(a.get("id")), number(b.get("id")));
        });
        String targetName = text(profile.get("name"));
        if (targetName.isBlank()) targetName = terminal;
        if (edges.isEmpty()) {
            stats.chainContinuous = false;
        } else {
            boolean continuous = true;
            for (int i = 0; i < edges.size(); i++) {
                String from = text(edges.get(i).get("invoice_from")).trim();
                String to = text(edges.get(i).get("invoice_to")).trim();
                if (from.isEmpty() || to.isEmpty()) {
                    continuous = false;
                    stats.issues.add("发票 " + text(edges.get(i).get("invoice_no")) + " 缺少开票方或受票方");
                }
                if (i + 1 < edges.size()) {
                    String nextFrom = text(edges.get(i + 1).get("invoice_from")).trim();
                    if (!to.equals(nextFrom)) {
                        continuous = false;
                        stats.issues.add("主体链不连续：" + to + " -> " + nextFrom);
                    }
                } else if (!to.equals(targetName) && !to.equals(terminal)) {
                    continuous = false;
                    stats.issues.add("最终受票方 " + to + " 与终端 " + targetName + " 不一致");
                }
            }
            stats.chainContinuous = continuous;
            if (!continuous) stats.valid = false;
        }
        stats.displayChain = new ArrayList<>(display.values());
        return stats;
    }

    private Set<String> flagNames(String column) {
        if (!"is_manufacturer_affiliate".equals(column) && !"is_import_agent".equals(column)) {
            return Set.of();
        }
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT name FROM public.md_customer WHERE " + column + " = ?", Boolean.TRUE);
        Set<String> names = new LinkedHashSet<>();
        for (Map<String, Object> row : rows) {
            String name = text(row.get("name")).trim();
            if (!name.isEmpty()) names.add(name);
        }
        return names;
    }

    private String heuristicType(String terminal) {
        if (terminal == null) return "OTHER";
        if (terminal.contains("医院")) return "PUBLIC_HOSPITAL";
        if (terminal.contains("药房")) return "RETAIL_PHARMACY";
        return "OTHER";
    }

    // ------------------------------------------------------------------ 复核/工单支撑

    private Map<String, Object> loadWarning(long id) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT * FROM public.terminal_warning_record WHERE id = ?", id);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "两票制预警记录不存在：" + id);
        }
        return rows.get(0);
    }

    private Map<String, Object> loadTicket(long ticketId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                SELECT id, warning_id, assignee_role, assignee_name, assignee_source,
                       status, note, created_by, created_at, updated_by, updated_at,
                       closed_by, closed_at, close_reason
                FROM tw.disposal_ticket WHERE id = ?
                """, ticketId);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "处置工单不存在：" + ticketId);
        }
        return rows.get(0);
    }

    private void ensureOpenTicket(long warningId, String role, String requestedAssignee,
                                  String note, CurrentActor.Actor actor) {
        List<Map<String, Object>> existing = jdbcTemplate.queryForList("""
                SELECT id FROM tw.disposal_ticket
                WHERE warning_id = ? AND status = 'OPEN' ORDER BY id LIMIT 1
                """, warningId);
        if (!existing.isEmpty()) {
            long ticketId = number(existing.get(0).get("id"));
            // 同一预警已有 OPEN 工单时不重复创建，仅补充最新处置说明。
            jdbcTemplate.update("""
                    UPDATE tw.disposal_ticket
                    SET note = ?, updated_by = ?, updated_at = now()
                    WHERE id = ? AND status = 'OPEN'
                    """, note, reviewerName(actor), ticketId);
            return;
        }
        boolean assigned = requestedAssignee != null && !requestedAssignee.isBlank();
        String assignee = assigned ? requestedAssignee.trim() : actor.name();
        String source = assigned ? "ASSIGNED" : "REVIEWER_FALLBACK";
        jdbcTemplate.update("""
                INSERT INTO tw.disposal_ticket
                (warning_id, assignee_role, assignee_name, assignee_source, status, note, created_by)
                VALUES (?, ?, ?, ?, 'OPEN', ?, ?)
                """, warningId, role, assignee, source, note, reviewerName(actor));
    }

    public List<Map<String,Object>> history(long warningId) {
        return jdbcTemplate.queryForList("""
                SELECT id, ticket_id, action, from_status, to_status, actor, actor_role, note, created_at
                FROM tw.review_history WHERE warning_id=? ORDER BY created_at DESC, id DESC
                """, warningId);
    }

    private void writeHistory(long warningId, Long ticketId, String action, String fromStatus,
                              String toStatus, String verdict, String note, CurrentActor.Actor actor) {
        jdbcTemplate.update("""
                INSERT INTO tw.review_history
                (warning_id, ticket_id, action, from_status, to_status, verdict, note, actor, actor_role)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, warningId, ticketId, action, fromStatus, toStatus, verdict,
                truncate(note, 500), reviewerName(actor), actor == null ? null : actor.role());
    }

    private void requireReviewRole(CurrentActor.Actor actor) {
        if (actor == null || !canReviewRole(actor.role())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "仅管理员/管理层/财务/销售总监/供应链可复核或处置两票制预警");
        }
    }

    private String normalizeTargetStatus(String status) {
        if (status == null || status.isBlank()) {
            throw unprocessable("复核状态不能为空");
        }
        String target = status.trim().toUpperCase(Locale.ROOT);
        if (!REVIEW_TARGET_STATUSES.contains(target)) {
            throw unprocessable("不支持的复核状态：" + status);
        }
        return target;
    }

    private String validateNote(String note) {
        String trimmed = note == null ? "" : note.trim();
        if (trimmed.isEmpty()) {
            throw unprocessable("复核/处置说明不能为空");
        }
        if (trimmed.length() > 500) {
            throw unprocessable("复核/处置说明不能超过 500 个字符");
        }
        return trimmed;
    }

    private String normalizeAssigneeRole(String assigneeRole) {
        if (assigneeRole == null || assigneeRole.isBlank()) return "";
        String role = assigneeRole.trim().toUpperCase(Locale.ROOT);
        if (!ASSIGNEE_ROLES.contains(role)) {
            throw unprocessable("不支持的被指派人角色：" + assigneeRole);
        }
        return role;
    }

    private boolean needsDisposalTicket(String status) {
        return "CONFIRMED_RISK".equals(status) || "NEED_EVIDENCE".equals(status)
                || "EXTERNAL_EVENT".equals(status);
    }

    private ResponseStatusException unprocessable(String message) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }

    private String reviewerName(CurrentActor.Actor actor) {
        if (actor == null) return "system";
        String username = actor.username();
        if (username != null && !username.isBlank()) return username;
        return actor.name();
    }

    private String text(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }

    private boolean bool(Object o) {
        if (o == null) return false;
        if (o instanceof Boolean b) return b;
        return "true".equalsIgnoreCase(String.valueOf(o).trim())
                || "1".equals(String.valueOf(o).trim())
                || "t".equalsIgnoreCase(String.valueOf(o).trim());
    }

    private Integer intOrNull(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.intValue();
        try {
            return Integer.parseInt(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private long number(Object o) {
        if (o instanceof Number n) return n.longValue();
        if (o == null) return 0L;
        try {
            return Long.parseLong(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static final class ChainStats {
        boolean valid = true;
        boolean chainContinuous = true;
        long salesDistinct;
        long logisticsDistinct;
        long internalDistinct;
        long exemptedManufacturer;
        long exemptedImportAgent;
        long salesCountedAfterExemption;
        long invoiceToManufacturerAffiliate;
        long invoiceToImportAgent;
        int duplicateRows;
        boolean hasSynthetic;
        boolean hasReal;
        boolean syntheticOnly;
        final List<String> issues = new ArrayList<>();
        final Set<String> sources = new LinkedHashSet<>();
        final List<String> policyViolations = new ArrayList<>();
        List<Map<String, Object>> displayChain = new ArrayList<>();
    }
}
