package com.jiangwei.salesAgent.service;

import com.jiangwei.salesAgent.entity.SalesOrder;
import com.jiangwei.salesAgent.repository.ProductRepository;
import com.jiangwei.salesAgent.repository.SalesOrderRepository;
import com.jiangwei.salesAgent.repository.SalesRegionRepository;
import com.jiangwei.salesAgent.repository.SalesRepRepository;
import com.jiangwei.salesAgent.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("销售问数事实源优先新 fin_invoice+ToB，旧 3C 仅降级标注")
class SalesFactSourceTest {

    @Mock
    private SalesOrderRepository orderRepository;
    @Mock
    private SalesRepRepository repRepository;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private SalesRegionRepository regionRepository;
    @Mock
    private JdbcTemplate jdbcTemplate;

    private final LocalDate start = LocalDate.of(2026, 11, 1);
    private final LocalDate end = LocalDate.of(2026, 11, 30);

    private SalesQueryService service() {
        return new SalesQueryService(orderRepository, repRepository, productRepository,
                regionRepository, jdbcTemplate);
    }

    @AfterEach
    void clear() {
        UserContext.clear();
    }

    @Test
    @DisplayName("SALES_REP 汇总优先新事实层且按本人 rep_id 过滤")
    void repTotalUsesNewFactsScopedToSelf() {
        UserContext.set(new UserContext.UserInfo(1L, "rep01", "SALES_REP", 1L, 100L));
        when(jdbcTemplate.queryForObject(contains("SELECT COUNT(*) FROM public.fin_invoice i"),
                eq(Long.class), any(Object[].class))).thenReturn(1L);
        when(jdbcTemplate.queryForObject(contains("SELECT COALESCE(SUM(x.amt), 0)"),
                eq(BigDecimal.class), any(Object[].class))).thenReturn(new BigDecimal("300.00"));

        SalesQueryService service = service();
        BigDecimal total = service.queryTotalAmount(null, start, end);

        assertEquals(0, new BigDecimal("300.00").compareTo(total));
        assertEquals(SalesQueryService.DS_NEW, service.lastDataSource());
        verify(jdbcTemplate, atLeastOnce()).queryForObject(contains("i.rep_id = ?"), eq(Long.class), any(Object[].class));
        verify(orderRepository, never()).sumAmountByRep(any(), any(), any());
        verify(orderRepository, never()).findAll();
    }

    @Test
    @DisplayName("SALES_MANAGER 汇总强制本大区 region_id，不受入参他区影响")
    void managerTotalUsesOwnRegion() {
        UserContext.set(new UserContext.UserInfo(4L, "mgr01", "SALES_MANAGER", 5L, null));
        when(jdbcTemplate.queryForObject(contains("SELECT COUNT(*) FROM public.fin_invoice i"),
                eq(Long.class), any(Object[].class))).thenReturn(1L);
        when(jdbcTemplate.queryForObject(contains("SELECT COALESCE(SUM(x.amt), 0)"),
                eq(BigDecimal.class), any(Object[].class))).thenReturn(new BigDecimal("500.00"));

        SalesQueryService service = service();
        BigDecimal total = service.queryTotalAmount(999L, start, end);

        assertEquals(0, new BigDecimal("500.00").compareTo(total));
        assertEquals(SalesQueryService.DS_NEW, service.lastDataSource());
        verify(jdbcTemplate, atLeastOnce()).queryForObject(contains("i.region_id = ?"), eq(Long.class), any(Object[].class));
        verify(orderRepository, never()).sumAmountByRegion(any(), any(), any());
    }

    @Test
    @DisplayName("新事实层无数据时降级旧 3C 口径并明确标注 LEGACY")
    void emptyNewFactsFallbacksToLegacyWithMarker() {
        UserContext.set(new UserContext.UserInfo(1L, "rep01", "SALES_REP", 1L, 100L));
        when(jdbcTemplate.queryForObject(contains("SELECT COUNT(*) FROM public.fin_invoice i"),
                eq(Long.class), any(Object[].class))).thenReturn(0L);
        when(orderRepository.sumAmountByRep(eq(100L), eq(start), eq(end)))
                .thenReturn(new BigDecimal("77.00"));

        SalesQueryService service = service();
        BigDecimal total = service.queryTotalAmount(null, start, end);

        assertEquals(0, new BigDecimal("77.00").compareTo(total));
        assertEquals(SalesQueryService.DS_LEGACY, service.lastDataSource());
        assertTrue(service.lastLegacy());
        assertTrue(service.dataSourceHint().contains("LEGACY_3C_ORDER"));
    }

    @Test
    @DisplayName("queryOrders 新事实层把发票/订单映射为订单视图，不查旧 3C 表")
    void queryOrdersMapsNewFacts() {
        UserContext.set(new UserContext.UserInfo(1L, "rep01", "SALES_REP", 1L, 100L));
        when(jdbcTemplate.queryForObject(contains("SELECT COUNT(*) FROM public.fin_invoice i"),
                eq(Long.class), any(Object[].class))).thenReturn(1L);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("invoice_id", 501L);
        row.put("invoice_no", "INV-SO-1");
        row.put("rep_id", 100L);
        row.put("region_id", 1L);
        row.put("product_id", 7L);
        row.put("amount", new BigDecimal("200.00"));
        row.put("cost_amount", new BigDecimal("120.00"));
        row.put("issue_date", java.sql.Date.valueOf("2026-11-10"));
        row.put("invoice_status", "ISSUED");
        row.put("sales_order_id", 88L);
        row.put("order_no", "SO-1");
        row.put("order_qty", 4);
        row.put("unit_price", new BigDecimal("50.00"));
        row.put("order_customer", "测试医院");
        row.put("order_status", "COMPLETED");
        row.put("customer_name", "测试医院");
        when(jdbcTemplate.queryForList(contains("LEFT JOIN public.md_customer c ON c.id = i.customer_id"),
                any(Object[].class))).thenReturn(List.of(row));

        SalesQueryService service = service();
        List<SalesOrder> orders = service.queryOrders(null, null, start, end);

        assertEquals(1, orders.size());
        SalesOrder order = orders.get(0);
        assertEquals("SO-1", order.getOrderNo());
        assertEquals(0, new BigDecimal("200.00").compareTo(order.getAmount()));
        assertEquals(0, new BigDecimal("80.00").compareTo(order.getProfit()));
        assertEquals("COMPLETED", order.getStatus());
        assertEquals("测试医院", order.getCustomerName());
        assertEquals(LocalDate.of(2026, 11, 10), order.getOrderDate());
        assertEquals(SalesQueryService.DS_NEW, service.lastDataSource());
        verify(orderRepository, never()).findByRepIdAndOrderDateBetween(any(), any(), any());
        verify(orderRepository, never()).findAll();
    }

    @Test
    @DisplayName("销售目标优先新 perf.sales_target_plan，经理强制本大区；无新目标返回 null 供降级")
    void targetPrefersPerfPlanAndScopesManager() {
        UserContext.set(new UserContext.UserInfo(4L, "mgr01", "SALES_MANAGER", 5L, null));
        when(jdbcTemplate.queryForObject(contains("SELECT COUNT(*) FROM perf.sales_target_plan"),
                eq(Long.class), any(Object[].class))).thenReturn(1L);
        when(jdbcTemplate.queryForObject(contains("SELECT COALESCE(SUM(target_revenue), 0) FROM perf.sales_target_plan"),
                eq(BigDecimal.class), any(Object[].class))).thenReturn(new BigDecimal("1000.00"));

        SalesQueryService service = service();
        BigDecimal target = service.queryTargetAmount(start, end, 999L);

        assertEquals(0, new BigDecimal("1000.00").compareTo(target));
        assertEquals(SalesQueryService.DS_NEW, service.lastDataSource());
        verify(jdbcTemplate, atLeastOnce()).queryForObject(contains("AND region_id = ?"),
                eq(Long.class), any(Object[].class));

        when(jdbcTemplate.queryForObject(contains("SELECT COUNT(*) FROM perf.sales_target_plan"),
                eq(Long.class), any(Object[].class))).thenReturn(0L);
        assertEquals(null, service.queryTargetAmount(start, end, 999L));
        assertEquals(SalesQueryService.DS_LEGACY, service.lastDataSource());
    }
}
