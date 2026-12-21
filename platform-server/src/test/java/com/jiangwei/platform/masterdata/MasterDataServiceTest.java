package com.jiangwei.platform.masterdata;

import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.platform.finance.CurrentActor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("主数据去重/批量导入/分页缓存/权限")
class MasterDataServiceTest {

    @Mock
    private JdbcTemplate jdbc;
    @Mock
    private AuditLogService audit;

    private static final CurrentActor.Actor ADMIN =
            new CurrentActor.Actor(1L, "admin", "管理员", "ADMIN", null);
    private static final CurrentActor.Actor SALES_REP =
            new CurrentActor.Actor(2L, "rep", "销售代表", "SALES_REP", 1L);
    private static final CurrentActor.Actor MEMBER =
            new CurrentActor.Actor(30L, "member", "普通员工", "MEMBER", null);

    private MasterDataService service() {
        return new MasterDataService(jdbc, audit);
    }

    @Test
    @DisplayName("客户编码/名称唯一：重复直接 409")
    void duplicateCustomerRejected() {
        when(jdbc.queryForList(contains("SELECT partner_id"), eq(Long.class), anyString())).thenReturn(List.of());
        when(jdbc.queryForObject(contains("SELECT COUNT(*) FROM public.md_customer"), eq(Long.class), any(Object[].class)))
                .thenReturn(1L);
        Map<String, Object> body = Map.of("code", "C-001", "name", "北京协和医院", "type", "HOSPITAL");

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service().createCustomer(ADMIN, body));

        assertEquals(HttpStatus.CONFLICT, ex.getStatusCode());
        verify(jdbc, never()).queryForObject(contains("INSERT INTO public.md_customer"), eq(Long.class), any(Object[].class));
    }

    @Test
    @DisplayName("创建客户写入审计并返回落库记录")
    void createCustomerAudits() {
        when(jdbc.queryForList(contains("SELECT partner_id"), eq(Long.class), anyString())).thenReturn(List.of());
        when(jdbc.queryForObject(contains("SELECT COUNT(*) FROM public.md_customer"), eq(Long.class), any(Object[].class)))
                .thenReturn(0L);
        when(jdbc.queryForObject(contains("INSERT INTO public.md_customer"), eq(Long.class), any(Object[].class)))
                .thenReturn(9L);
        when(jdbc.queryForList(contains("FROM public.md_customer WHERE id = ?"), eq(9L)))
                .thenReturn(List.of(Map.of("id", 9L, "code", "C-100", "name", "新客户")));
        Map<String, Object> body = Map.of("code", "C-100", "name", "新客户", "type", "HOSPITAL",
                "creditLimit", "500000", "paymentTermsDays", "60");

        Map<String, Object> result = service().createCustomer(ADMIN, body);

        assertEquals(9L, result.get("id"));
        verify(audit).logStrictAs(eq(1L), eq("admin"), eq("ADMIN"), eq("MASTER_CUSTOMER_CREATE"),
                eq("masterdata"), eq(9L), org.mockito.ArgumentMatchers.anyMap());
    }

    @Test
    @DisplayName("批量导入先在内存校验：缺编码/名称重复时 400 且不访问数据库")
    void importCustomerValidationRejectsWholeBatch() {
        Map<String, Object> body = Map.of("items", List.of(
                Map.of("code", "C-1", "name", "甲"),
                Map.of("code", "C-1", "name", "乙")));

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service().importCustomers(ADMIN, body));

        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("批量导入客户合法数据按 code 幂等 upsert 并审计")
    void importCustomersIdempotentUpsert() {
        when(jdbc.queryForList(contains("SELECT partner_id"), eq(Long.class), anyString())).thenReturn(List.of());
        when(jdbc.queryForList(contains("SELECT id FROM public.md_customer WHERE lower(btrim(code))"), eq(Long.class), eq("C-1")))
                .thenReturn(List.of());
        when(jdbc.queryForList(contains("SELECT id FROM public.md_customer WHERE lower(btrim(code))"), eq(Long.class), eq("C-2")))
                .thenReturn(List.of(22L));
        when(jdbc.queryForObject(contains("SELECT COUNT(*) FROM public.md_customer"), eq(Long.class), any(Object[].class))).thenReturn(0L);
        when(jdbc.queryForObject(contains("INSERT INTO public.md_customer"), eq(Long.class), any(Object[].class))).thenReturn(10L);
        when(jdbc.queryForList(contains("FROM public.md_customer WHERE id = ?"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 10L)), List.of(Map.of("id", 22L)));
        when(jdbc.update(contains("UPDATE public.md_customer SET"), any(Object[].class))).thenReturn(1);
        Map<String, Object> body = Map.of("items", List.of(
                Map.of("code", "C-1", "name", "甲", "type", "HOSPITAL"),
                Map.of("code", "C-2", "name", "乙", "type", "PHARMACY")));

        Map<String, Object> result = service().importCustomers(ADMIN, body);

        assertEquals(1, result.get("created"));
        assertEquals(1, result.get("updated"));
        verify(jdbc).queryForObject(contains("INSERT INTO public.md_customer"), eq(Long.class), any(Object[].class));
        verify(jdbc).update(contains("UPDATE public.md_customer SET"), any(Object[].class));
        verify(audit).logStrictAs(eq(1L), eq("admin"), eq("ADMIN"), eq("MASTER_CUSTOMER_IMPORT"),
                eq("masterdata"), eq("batch"), org.mockito.ArgumentMatchers.anyMap());
    }

    @Test
    @DisplayName("客户分页列表：销售代表按本人客户范围过滤，返回 total/page/size")
    void listCustomersScopedAndPaginated() {
        when(jdbc.queryForObject(contains("SELECT COUNT(*) FROM public.md_customer c"), eq(Long.class), any(Object[].class)))
                .thenReturn(1L);
        when(jdbc.queryForList(contains("a.rep_id = ?"), any(Object[].class)))
                .thenReturn(List.of(Map.of("id", 10L, "name", "本人客户")));

        MasterDataService service = service();
        Map<String, Object> result = service.listCustomers(SALES_REP, 0, 20, null, null);

        assertEquals(1L, result.get("total"));
        assertEquals(0, result.get("page"));
        assertEquals(20, result.get("size"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) result.get("items");
        assertEquals(1, items.size());
        verify(jdbc).queryForObject(contains("a.rep_id = ?"), eq(Long.class), any(Object[].class));

        // 归属变化必须即时生效，不能复用上次的客户结果。
        service.listCustomers(SALES_REP, 0, 20, null, null);
        verify(jdbc, org.mockito.Mockito.times(2)).queryForList(contains("a.effective_from <= CURRENT_DATE"), any(Object[].class));
    }

    @Test
    void rejectsStaleChangesAndAliasTakeovers() {
        when(jdbc.queryForList(contains("SELECT xmin"), eq(String.class), eq(9L))).thenReturn(List.of("11"));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service().updateCustomer(ADMIN, 9L, Map.of("version", "10", "name", "更新"))).getStatusCode());
        when(jdbc.queryForList(contains("SELECT partner_id"), eq(Long.class), eq("别名"))).thenReturn(List.of(8L));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class,
                () -> service().updateCustomer(ADMIN, 9L, Map.of("name", "别名"))).getStatusCode());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    @DisplayName("普通员工不可读取主数据；非管理员不可写入")
    void rolePermissions() {
        ResponseStatusException ex1 = assertThrows(ResponseStatusException.class,
                () -> service().listCustomers(MEMBER, 0, 20, null, null));
        assertEquals(HttpStatus.FORBIDDEN, ex1.getStatusCode());
        ResponseStatusException ex2 = assertThrows(ResponseStatusException.class,
                () -> service().createSupplier(SALES_REP, Map.of("code", "S-9", "name", "供应商", "type", "API")));
        assertEquals(HttpStatus.FORBIDDEN, ex2.getStatusCode());
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("终端 party_id/别名解析客户主数据并返回 SKU 映射")
    void resolveTerminalReturnsCustomerAndSkus() {
        when(jdbc.queryForList(contains("WHERE c.party_id = ?"), eq("HC-P-06-004")))
                .thenReturn(List.of(Map.of("id", 44L, "name", "云川医药", "party_id", "HC-P-06-004")));
        when(jdbc.queryForList(contains("FROM public.md_product_alias a JOIN sales.product p")))
                .thenReturn(List.of(Map.of("alias_code", "HC-001", "product_id", 1L)));

        Map<String, Object> result = service().resolveTerminal(ADMIN, "HC-P-06-004");

        assertNotNull(result);
        assertEquals(44L, result.get("id"));
        verify(jdbc).queryForList(contains("FROM public.md_product_alias a JOIN sales.product p"));
    }

    @Test
    @DisplayName("产品批量导入校验单价必须大于 0 且编码不重复")
    void importProductsValidates() {
        Map<String, Object> body = Map.of("items", List.of(
                Map.of("skuCode", "PH-9001", "name", "测试药", "unitPrice", "0", "cost", "1")));
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service().importProducts(ADMIN, body));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
        verifyNoInteractions(jdbc);
    }

    @Test
    @DisplayName("终端映射：party_id 未命中时按 md_terminal_alias 别名命中，并带出冻结/信用字段")
    void resolveTerminalFallsBackToAliasAndExposesCreditFields() {
        when(jdbc.queryForList(contains("WHERE c.party_id = ?"), eq("终端别名A"))).thenReturn(List.of());
        when(jdbc.queryForList(contains("FROM public.md_terminal_alias a JOIN public.md_customer c"),
                eq("终端别名A")))
                .thenReturn(List.of(Map.of("id", 44L, "name", "云川医药", "match_source", "ALIAS",
                        "credit_limit", 5000, "credit_hold", true, "status", "ACTIVE")));
        when(jdbc.queryForList(contains("FROM public.md_product_alias a JOIN sales.product p")))
                .thenReturn(List.of());

        Map<String, Object> result = service().resolveTerminal(ADMIN, "终端别名A");

        assertEquals(44L, result.get("id"));
        assertEquals("ALIAS", result.get("match_source"));
        assertEquals(Boolean.TRUE, result.get("credit_hold"));
        verify(jdbc).queryForList(contains("WHERE c.party_id = ?"), eq("终端别名A"));
        verify(jdbc).queryForList(contains("FROM public.md_terminal_alias a JOIN public.md_customer c"), eq("终端别名A"));
    }
}
