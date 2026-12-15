package com.jiangwei.platform.masterdata;

import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.finance.CurrentActor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("两票制核验规则与复核状态机")
class TerminalTwoInvoiceServiceTest {

    private static final CurrentActor.Actor ADMIN =
            new CurrentActor.Actor(1L, "admin", "管理员", "ADMIN");
    private static final CurrentActor.Actor FINANCE =
            new CurrentActor.Actor(20L, "chenjing", "陈静", "FINANCE");
    private static final CurrentActor.Actor SALES_REP =
            new CurrentActor.Actor(2L, "sales", "销售代表", "SALES_REP");

    // ------------------------------------------------------------------ 规则

    @Test
    @DisplayName("缺少政策时返回 DATA_GAP，不能默认 99 层合规")
    void missingPolicyIsDataGap() {
        Fixture f = new Fixture();
        f.policy = null;
        Map<String, Object> result = f.service().evaluateById(1L);

        assertEquals("DATA_GAP", result.get("verdict"));
        assertEquals(false, result.get("policy_found"));
        assertNull(result.get("max_invoice_layers"));
        assertFalse(String.valueOf(result.get("verdict_reason")).contains("99"));
    }

    @Test
    @DisplayName("政策按客户省份匹配，输出省级政策编号")
    void policyMatchesCustomerProvince() {
        Fixture f = new Fixture();
        f.profile.put("province_code", "GD");
        f.policy.put("province_code", "GD");
        Map<String, Object> result = f.service().evaluateById(1L);

        assertEquals("COMPLIANT", result.get("verdict"));
        assertEquals("GD", result.get("province_code"));
        assertEquals("GD", result.get("policy_province_code"));
    }

    @Test
    @DisplayName("profile 优先走 md_terminal_alias 别名")
    void profilePrefersAlias() {
        Fixture f = new Fixture();
        f.useAlias = true;
        f.profile.put("_source", "ALIAS");
        Map<String, Object> result = f.service().evaluateById(1L);

        assertEquals("ALIAS", result.get("profile_source"));
        assertEquals("COMPLIANT", result.get("verdict"));
    }

    @Test
    @DisplayName("客户主数据豁免生效并写明依据")
    void customerExemptionAppliesWithBasis() {
        Fixture f = new Fixture();
        f.profile.put("two_invoice_exempt", true);
        f.profile.put("exempt_reason", "国家专项采购豁免（演示依据）");
        f.chain = new ArrayList<>();
        Map<String, Object> result = f.service().evaluateById(1L);

        assertEquals("NOT_APPLICABLE", result.get("verdict"));
        assertEquals(true, result.get("exemption_applied"));
        assertEquals("国家专项采购豁免（演示依据）", result.get("exemption_basis"));
        assertTrue(String.valueOf(result.get("verdict_reason")).contains("国家专项采购豁免"));
    }

    @Test
    @DisplayName("标记豁免但缺少豁免依据时转 DATA_GAP")
    void exemptionWithoutReasonIsDataGap() {
        Fixture f = new Fixture();
        f.profile.put("two_invoice_exempt", true);
        f.profile.put("exempt_reason", " ");
        Map<String, Object> result = f.service().evaluateById(1L);

        assertEquals("DATA_GAP", result.get("verdict"));
        assertEquals(false, result.get("exemption_applied"));
    }

    @Test
    @DisplayName("非公立终端优先 NOT_APPLICABLE，即使没有发票链")
    void nonPublicIsNotApplicable() {
        Fixture f = new Fixture();
        f.profile.put("terminal_type", "RETAIL_PHARMACY");
        f.chain = new ArrayList<>();
        Map<String, Object> result = f.service().evaluateById(1L);

        assertEquals("NOT_APPLICABLE", result.get("verdict"));
        assertEquals(false, result.get("actionable"));
    }

    @Test
    @DisplayName("公立医院少于 2 层发票转 DATA_GAP，不直接 COMPLIANT")
    void publicHospitalInsufficientLayersIsDataGap() {
        Fixture f = new Fixture();
        f.chain = new ArrayList<>(List.of(
                inv(1, "INV-1", "生产企业", "测试医院", "SALES_INVOICE", "SEED")));
        Map<String, Object> result = f.service().evaluateById(1L);

        assertEquals("DATA_GAP", result.get("verdict"));
        assertEquals(1L, ((Number) result.get("sales_layers")).longValue());
    }

    @Test
    @DisplayName("按发票号去重计层：重复发票号不虚增层级")
    void duplicateInvoiceNumbersCountOnce() {
        Fixture f = new Fixture();
        f.chain = new ArrayList<>(List.of(
                inv(1, "INV-1", "生产企业", "商业集团", "SALES_INVOICE", "SEED"),
                inv(2, "INV-1", "生产企业", "商业集团", "SALES_INVOICE", "SEED"),
                inv(3, "INV-2", "商业集团", "测试医院", "SALES_INVOICE", "SEED")));
        Map<String, Object> result = f.service().evaluateById(1L);

        assertEquals("COMPLIANT", result.get("verdict"));
        assertEquals(2L, ((Number) result.get("sales_layers")).longValue());
    }

    @Test
    @DisplayName("三张不同发票号的销售发票判 EXCEEDED")
    void threeDistinctSalesInvoicesExceeded() {
        Fixture f = new Fixture();
        f.chain = new ArrayList<>(List.of(
                inv(1, "INV-1", "生产企业", "商业集团", "SALES_INVOICE", "SEED"),
                inv(2, "INV-2", "商业集团", "区域公司", "SALES_INVOICE", "SEED"),
                inv(3, "INV-3", "区域公司", "测试医院", "SALES_INVOICE", "SEED")));
        Map<String, Object> result = f.service().evaluateById(1L);

        assertEquals("EXCEEDED", result.get("verdict"));
        assertEquals(3L, ((Number) result.get("sales_layers")).longValue());
    }

    @Test
    @DisplayName("主体链不连续时转 DATA_GAP")
    void brokenChainIsDataGap() {
        Fixture f = new Fixture();
        f.chain = new ArrayList<>(List.of(
                inv(1, "INV-1", "生产企业", "商业集团", "SALES_INVOICE", "SEED"),
                inv(2, "INV-2", "其他公司", "测试医院", "SALES_INVOICE", "SEED")));
        Map<String, Object> result = f.service().evaluateById(1L);

        assertEquals("DATA_GAP", result.get("verdict"));
        assertEquals(false, result.get("chain_continuous"));
        assertFalse(((List<?>) result.get("chain_issues")).isEmpty());
    }

    @Test
    @DisplayName("3PL 标志真正生效：不允许无票委托配送时物流计入层级")
    void thirdPartyLogisticsFlagApplies() {
        Fixture f = new Fixture();
        f.chain = new ArrayList<>(List.of(
                inv(1, "INV-1", "生产企业", "商业集团", "SALES_INVOICE", "SEED"),
                inv(2, "INV-2", "商业集团", "测试医院", "SALES_INVOICE", "SEED"),
                inv(3, "LOG-1", "商业集团", "测试医院", "LOGISTICS_ONLY", "SEED")));
        f.policy.put("allow_3pl_no_invoice", true);
        assertEquals("COMPLIANT", f.service().evaluateById(1L).get("verdict"));

        f.policy.put("allow_3pl_no_invoice", false);
        Map<String, Object> denied = f.service().evaluateById(1L);
        assertEquals("EXCEEDED", denied.get("verdict"));
        assertEquals(1L, ((Number) denied.get("logistics_layers")).longValue());
        assertEquals(3L, ((Number) denied.get("effective_layers")).longValue());
    }

    @Test
    @DisplayName("集团内部调拨超过 max_internal_invoices 判 EXCEEDED")
    void internalTransferCapApplies() {
        Fixture f = new Fixture();
        f.policy.put("max_internal_invoices", 1);
        f.chain = new ArrayList<>(List.of(
                inv(1, "INV-1", "生产企业", "商业集团", "SALES_INVOICE", "SEED"),
                inv(2, "INT-1", "商业集团", "区域一", "INTERNAL_TRANSFER", "SEED"),
                inv(3, "INT-2", "区域一", "区域二", "INTERNAL_TRANSFER", "SEED"),
                inv(4, "INV-2", "区域二", "测试医院", "SALES_INVOICE", "SEED")));
        Map<String, Object> result = f.service().evaluateById(1L);

        assertEquals("EXCEEDED", result.get("verdict"));
        assertEquals(2L, ((Number) result.get("internal_layers")).longValue());
    }

    @Test
    @DisplayName("生产企业关联公司标志真正生效：允许时进入关联公司的发票不计层")
    void manufacturerAffiliateFlagApplies() {
        Fixture f = new Fixture();
        f.chain = new ArrayList<>(List.of(
                inv(1, "INV-1", "生产企业", "关联公司", "SALES_INVOICE", "SEED"),
                inv(2, "INV-2", "关联公司", "商业集团", "SALES_INVOICE", "SEED"),
                inv(3, "INV-3", "商业集团", "测试医院", "SALES_INVOICE", "SEED")));
        f.manufacturerAffiliates.add("关联公司");
        f.policy.put("allow_manufacturer_affiliate", true);
        assertEquals("COMPLIANT", f.service().evaluateById(1L).get("verdict"));

        f.policy.put("allow_manufacturer_affiliate", false);
        assertEquals("EXCEEDED", f.service().evaluateById(1L).get("verdict"));
    }

    @Test
    @DisplayName("SEED 证据标记低置信度并提示")
    void seedEvidenceIsMarkedLowConfidence() {
        Fixture f = new Fixture();
        Map<String, Object> result = f.service().evaluateById(1L);

        assertEquals("LOW", result.get("evidence_confidence"));
        assertEquals(true, result.get("synthetic_evidence"));
        assertNotNull(result.get("evidence_warning"));
        assertTrue(String.valueOf(result.get("verdict_reason")).contains("SEED"));
    }

    // ------------------------------------------------------------------ 复核状态机

    @Test
    @DisplayName("非复核角色不可复核，且不触碰数据库")
    void reviewRejectsSalesRep() {
        Fixture f = new Fixture();
        JdbcTemplate jdbc = f.jdbc();
        TerminalTwoInvoiceService service = new TerminalTwoInvoiceService(jdbc, mock(AuditLogService.class));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.review(1L, "CONFIRMED_RISK", "风险确认", "SALES", "张三", SALES_REP));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("记录不存在返回 404")
    void reviewMissingRecordIsNotFound() {
        Fixture f = new Fixture();
        f.warnings.clear();
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> f.service().review(1L, "CONFIRMED_RISK", "风险确认", "SALES", "张三", FINANCE));
        assertEquals(HttpStatus.NOT_FOUND, ex.getStatusCode());
    }

    @Test
    @DisplayName("已复核记录不可直接覆写")
    void reviewRejectsAlreadyReviewed() {
        Fixture f = new Fixture();
        f.warning.put("review_status", "FALSE_POSITIVE");
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> f.service().review(1L, "CONFIRMED_RISK", "风险确认", "SALES", "张三", FINANCE));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
    }

    @Test
    @DisplayName("COMPLIANT/NOT_APPLICABLE 非风险记录不可复核")
    void reviewRejectsNonRiskVerdict() {
        Fixture f = new Fixture();
        ResponseStatusException compliant = assertThrows(ResponseStatusException.class,
                () -> f.service().review(1L, "CONFIRMED_RISK", "风险确认", "SALES", "张三", FINANCE));
        assertEquals(HttpStatus.CONFLICT, compliant.getStatusCode());

        Fixture f2 = new Fixture();
        f2.profile.put("terminal_type", "RETAIL_PHARMACY");
        ResponseStatusException na = assertThrows(ResponseStatusException.class,
                () -> f2.service().review(1L, "CONFIRMED_RISK", "风险确认", "SALES", "张三", FINANCE));
        assertEquals(HttpStatus.CONFLICT, na.getStatusCode());
    }

    @Test
    @DisplayName("状态/说明/指派角色校验")
    void reviewValidatesInput() {
        Fixture f = new Fixture();
        // 构造超限记录，使状态校验通过后能走到输入校验
        f.chain = threeInvoiceChain();

        ResponseStatusException badStatus = assertThrows(ResponseStatusException.class,
                () -> f.service().review(1L, "REVIEWED", "说明", "SALES", "张三", FINANCE));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, badStatus.getStatusCode());

        ResponseStatusException blankNote = assertThrows(ResponseStatusException.class,
                () -> f.service().review(1L, "CONFIRMED_RISK", "  ", "SALES", "张三", FINANCE));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, blankNote.getStatusCode());

        ResponseStatusException badRole = assertThrows(ResponseStatusException.class,
                () -> f.service().review(1L, "CONFIRMED_RISK", "说明", "HACKER", "张三", FINANCE));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, badRole.getStatusCode());
    }

    @Test
    @DisplayName("复核成功：写入状态、创建 OPEN 工单、写历史与审计（含前后值/操作人）")
    void reviewSuccessCreatesTicketAndAudit() {
        Fixture f = new Fixture();
        f.chain = threeInvoiceChain();
        JdbcTemplate jdbc = f.jdbc();
        AuditLogService audit = mock(AuditLogService.class);
        TerminalTwoInvoiceService service = new TerminalTwoInvoiceService(jdbc, audit);

        Map<String, Object> result = service.review(1L, "CONFIRMED_RISK", "确认三票", "SALES", "张三", FINANCE);
        assertNotNull(result);

        verify(jdbc).update(contains("UPDATE public.terminal_warning_record"), any(Object[].class));
        verify(jdbc).update(contains("INSERT INTO tw.disposal_ticket"), any(Object[].class));
        verify(jdbc).update(contains("INSERT INTO tw.review_history"), any(Object[].class));
        verify(audit).log(eq("TWO_INVOICE_REVIEW"), eq("terminal_warning_record"), eq(1L),
                contains("before={review_status=UNREVIEWED,verdict=EXCEEDED}"));
        verify(audit).log(eq("TWO_INVOICE_REVIEW"), eq("terminal_warning_record"), eq(1L),
                contains("operator=chenjing"));
    }

    @Test
    @DisplayName("同一预警已有 OPEN 工单时重复复核不重复创建工单")
    void reviewDoesNotDuplicateOpenTicket() {
        Fixture f = new Fixture();
        f.chain = threeInvoiceChain();
        f.existingOpenTicket = true;
        JdbcTemplate jdbc = f.jdbc();
        TerminalTwoInvoiceService service = new TerminalTwoInvoiceService(jdbc, mock(AuditLogService.class));

        service.review(1L, "CONFIRMED_RISK", "确认三票", "SALES", "张三", FINANCE);

        verify(jdbc, never()).update(contains("INSERT INTO tw.disposal_ticket"), any(Object[].class));
        verify(jdbc).update(contains("UPDATE tw.disposal_ticket"), any(Object[].class));
    }

    @Test
    @DisplayName("0 行更新返回 409，不写审计")
    void reviewZeroRowUpdateReturns409() {
        Fixture f = new Fixture();
        f.chain = threeInvoiceChain();
        JdbcTemplate jdbc = f.jdbc();
        when(jdbc.update(contains("UPDATE public.terminal_warning_record"), any(Object[].class)))
                .thenReturn(0);
        AuditLogService audit = mock(AuditLogService.class);
        TerminalTwoInvoiceService service = new TerminalTwoInvoiceService(jdbc, audit);

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service.review(1L, "CONFIRMED_RISK", "确认三票", "SALES", "张三", FINANCE));
        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(audit, never()).log(anyString(), anyString(), any(), anyString());
    }

    @Test
    @DisplayName("重开仅管理员可用，重开后回到 UNREVIEWED 并关闭 OPEN 工单")
    void reopenOnlyAdmin() {
        Fixture f = new Fixture();
        f.warning.put("review_status", "CONFIRMED_RISK");
        JdbcTemplate jdbc = f.jdbc();
        TerminalTwoInvoiceService service = new TerminalTwoInvoiceService(jdbc, mock(AuditLogService.class));

        ResponseStatusException forbidden = assertThrows(ResponseStatusException.class,
                () -> service.reopen(1L, "重开说明", FINANCE));
        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatusCode());

        service.reopen(1L, "重开说明", ADMIN);
        verify(jdbc).update(contains("SET review_status = 'UNREVIEWED'"), any(Object[].class));
        verify(jdbc).update(contains("UPDATE tw.disposal_ticket"), any(Object[].class));
        verify(jdbc).update(contains("INSERT INTO tw.review_history"), any(Object[].class));
    }

    @Test
    @DisplayName("工单关闭/转派：不存在的工单 404，非 OPEN 409，转派需真实被指派人")
    void ticketCloseAndTransferValidation() {
        Fixture f = new Fixture();
        f.tickets.put(9L, ticket(9L, 1L, "OPEN"));
        JdbcTemplate jdbc = f.jdbc();
        TerminalTwoInvoiceService service = new TerminalTwoInvoiceService(jdbc, mock(AuditLogService.class));

        ResponseStatusException missing = assertThrows(ResponseStatusException.class,
                () -> service.closeTicket(99L, "关闭", FINANCE));
        assertEquals(HttpStatus.NOT_FOUND, missing.getStatusCode());

        f.tickets.put(10L, ticket(10L, 1L, "CLOSED"));
        ResponseStatusException closed = assertThrows(ResponseStatusException.class,
                () -> service.closeTicket(10L, "关闭", FINANCE));
        assertEquals(HttpStatus.CONFLICT, closed.getStatusCode());

        ResponseStatusException badRole = assertThrows(ResponseStatusException.class,
                () -> service.transferTicket(9L, "HACKER", "李四", "转派", FINANCE));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, badRole.getStatusCode());

        ResponseStatusException noName = assertThrows(ResponseStatusException.class,
                () -> service.transferTicket(9L, "SALES", " ", "转派", FINANCE));
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, noName.getStatusCode());

        Map<String, Object> closedTicket = service.closeTicket(9L, "处置完成", FINANCE);
        assertEquals("OPEN", closedTicket.get("status")); // 第二次 loadTicket 返回夹具，验证更新调用
        verify(jdbc).update(contains("SET status = 'CLOSED'"), any(Object[].class));

        service.transferTicket(9L, "COMPLIANCE", "李四", "转合规", FINANCE);
        verify(jdbc).update(contains("assignee_role = ?"), any(Object[].class));
        verify(jdbc, atLeastOnce()).update(contains("INSERT INTO tw.review_history"), any(Object[].class));
    }

    @Test
    @DisplayName("复核/重开/工单接口均有事务注解")
    void mutatingMethodsAreTransactional() throws Exception {
        Method review = TerminalTwoInvoiceService.class.getMethod("review", long.class, String.class,
                String.class, String.class, String.class, CurrentActor.Actor.class);
        Method reopen = TerminalTwoInvoiceService.class.getMethod("reopen", long.class, String.class,
                CurrentActor.Actor.class);
        Method close = TerminalTwoInvoiceService.class.getMethod("closeTicket", long.class, String.class,
                CurrentActor.Actor.class);
        Method transfer = TerminalTwoInvoiceService.class.getMethod("transferTicket", long.class, String.class,
                String.class, String.class, CurrentActor.Actor.class);

        assertTrue(review.isAnnotationPresent(Transactional.class));
        assertTrue(reopen.isAnnotationPresent(Transactional.class));
        assertTrue(close.isAnnotationPresent(Transactional.class));
        assertTrue(transfer.isAnnotationPresent(Transactional.class));
    }

    // ------------------------------------------------------------------ 夹具

    private static List<Map<String, Object>> threeInvoiceChain() {
        return new ArrayList<>(List.of(
                inv(1, "INV-1", "生产企业", "商业集团", "SALES_INVOICE", "SEED"),
                inv(2, "INV-2", "商业集团", "区域公司", "SALES_INVOICE", "SEED"),
                inv(3, "INV-3", "区域公司", "测试医院", "SALES_INVOICE", "SEED")));
    }

    private static Map<String, Object> inv(long id, String no, String from, String to,
                                           String type, String source) {
        return m("id", id, "invoice_no", no, "invoice_from", from, "invoice_to", to,
                "invoice_date", String.format("2026-11-%02d", id), "amount", 100,
                "invoice_type", type, "evidence_source", source);
    }

    private static Map<String, Object> ticket(long id, long warningId, String status) {
        return m("id", id, "warning_id", warningId, "assignee_role", "SALES",
                "assignee_name", "张三", "status", status, "note", "说明");
    }

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }

    private final class Fixture {
        Map<String, Object> warning = m("id", 1L, "terminal", "测试医院", "product", "HC-001",
                "batch_ym", "202611", "review_status", "UNREVIEWED");
        Map<String, Object> profile = m("id", 100L, "name", "测试医院", "terminal_type", "PUBLIC_HOSPITAL",
                "province_code", "JS", "two_invoice_exempt", false, "exempt_reason", null,
                "_source", "NAME");
        Map<String, Object> policy = m("province_code", "JS", "terminal_type", "PUBLIC_HOSPITAL",
                "max_invoice_layers", 2, "allow_3pl_no_invoice", true,
                "allow_group_internal_transfer", true, "allow_manufacturer_affiliate", true,
                "allow_import_agent", true, "max_internal_invoices", 1, "legal_basis", "测试政策依据");
        List<Map<String, Object>> chain = new ArrayList<>(List.of(
                inv(1, "INV-1", "生产企业", "商业集团", "SALES_INVOICE", "SEED"),
                inv(2, "INV-2", "商业集团", "测试医院", "SALES_INVOICE", "SEED")));
        Map<Long, Map<String, Object>> warnings = new HashMap<>();
        Map<Long, Map<String, Object>> tickets = new HashMap<>();
        Set<String> manufacturerAffiliates = new HashSet<>();
        Set<String> importAgents = new HashSet<>();
        boolean useAlias = false;
        boolean existingOpenTicket = false;

        Fixture() {
            warnings.put(1L, warning);
            profile = new LinkedHashMap<>(profile);
        }

        TerminalTwoInvoiceService service() {
            return new TerminalTwoInvoiceService(jdbc(), mock(AuditLogService.class));
        }

        JdbcTemplate jdbc() {
            JdbcTemplate jdbc = mock(JdbcTemplate.class);
            when(jdbc.queryForList(anyString(), any(Object[].class))).thenAnswer(inv -> {
                String sql = inv.getArgument(0, String.class);
                Object[] rawArgs = inv.getArguments();
                Object[] args = (rawArgs.length == 2 && rawArgs[1] instanceof Object[] nested)
                        ? nested
                        : java.util.Arrays.copyOfRange(rawArgs, 1, rawArgs.length);
                if (sql.contains("FROM public.md_terminal_alias")) {
                    return useAlias ? List.of(profile) : List.of();
                }
                if (sql.contains("FROM public.md_customer WHERE name")) {
                    return useAlias ? List.of() : List.of(profile);
                }
                if (sql.contains("FROM public.terminal_rank")) {
                    return List.of();
                }
                if (sql.contains("FROM tw.invoice_chain")) {
                    return chain;
                }
                if (sql.contains("is_manufacturer_affiliate")) {
                    return nameRows(manufacturerAffiliates);
                }
                if (sql.contains("is_import_agent")) {
                    return nameRows(importAgents);
                }
                if (sql.contains("FROM tw.two_invoice_policy")) {
                    return policy == null ? List.of() : List.of(policy);
                }
                if (sql.contains("FROM public.terminal_warning_record WHERE id")) {
                    long id = ((Number) args[0]).longValue();
                    Map<String, Object> row = warnings.get(id);
                    return row == null ? List.of() : List.of(row);
                }
                if (sql.contains("SELECT id FROM tw.disposal_ticket")) {
                    return existingOpenTicket ? List.of(m("id", 9L)) : List.of();
                }
                if (sql.contains("FROM tw.disposal_ticket WHERE id")) {
                    long id = ((Number) args[0]).longValue();
                    Map<String, Object> row = tickets.get(id);
                    return row == null ? List.of() : List.of(row);
                }
                return List.of();
            });
            when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
            return jdbc;
        }

        private List<Map<String, Object>> nameRows(Set<String> names) {
            List<Map<String, Object>> rows = new ArrayList<>();
            for (String name : names) rows.add(m("name", name));
            return rows;
        }
    }
}
