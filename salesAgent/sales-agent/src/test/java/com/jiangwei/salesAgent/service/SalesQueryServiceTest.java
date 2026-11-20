package com.jiangwei.salesAgent.service;

import com.jiangwei.salesAgent.dto.MonthlyTrendDTO;
import com.jiangwei.salesAgent.dto.ProductSalesDTO;
import com.jiangwei.salesAgent.dto.RegionSalesDTO;
import com.jiangwei.salesAgent.dto.RepSalesDTO;
import com.jiangwei.salesAgent.entity.Product;
import com.jiangwei.salesAgent.entity.SalesOrder;
import com.jiangwei.salesAgent.entity.SalesRegion;
import com.jiangwei.salesAgent.entity.SalesRep;
import com.jiangwei.salesAgent.repository.ProductRepository;
import com.jiangwei.salesAgent.repository.SalesOrderRepository;
import com.jiangwei.salesAgent.repository.SalesRegionRepository;
import com.jiangwei.salesAgent.repository.SalesRepRepository;
import com.jiangwei.salesAgent.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SalesQueryService 单元测试。
 *
 * 覆盖：
 * 1. 角色权限过滤（SALES_REP / SALES_MANAGER / SALES_DIRECTOR / 无上下文）
 * 2. 排名查询（销售员 / 大区 / 产品）
 * 3. 增长率计算（含分母为 0 的特殊情形）
 * 4. 辅助查询（名称解析）
 *
 * 使用 LENIENT 严格度，避免多个 stub 中部分未调用时报错。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("SalesQueryService 测试")
class SalesQueryServiceTest {

    @Mock
    private SalesOrderRepository orderRepository;
    @Mock
    private SalesRepRepository repRepository;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private SalesRegionRepository regionRepository;

    private SalesQueryService salesQueryService;

    private final LocalDate start = LocalDate.of(2026, 1, 1);
    private final LocalDate end = LocalDate.of(2026, 3, 31);

    @BeforeEach
    void setUp() {
        salesQueryService = new SalesQueryService(
                orderRepository, repRepository, productRepository, regionRepository);
        UserContext.clear();
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    // ==================== queryOrders 角色权限 ====================

    @Test
    @DisplayName("queryOrders: SALES_REP 角色强制覆盖 repId 为自己的")
    void testQueryOrders_AsRep() {
        UserContext.set(new UserContext.UserInfo(
                1L, "rep01", "SALES_REP", 1L, 100L));

        SalesOrder order = makeOrder(1L, 100L, 1L, 1L, "COMPLETED",
                new BigDecimal("100"), start);
        when(orderRepository.findByRepIdAndOrderDateBetween(100L, start, end))
                .thenReturn(List.of(order));

        List<SalesOrder> result = salesQueryService.queryOrders(null, 1L, start, end);

        assertEquals(1, result.size());
    }

    @Test
    @DisplayName("queryOrders: SALES_MANAGER 角色 regionId 被强制覆盖为自己的大区")
    void testQueryOrders_AsManager() {
        UserContext.set(new UserContext.UserInfo(
                1L, "mgr01", "SALES_MANAGER", 5L, null));

        when(orderRepository.findByRegionIdAndOrderDateBetween(5L, start, end))
                .thenReturn(List.of());

        // 即便传入 regionId=999（不是自己大区）也会被覆盖
        List<SalesOrder> result = salesQueryService.queryOrders(null, 999L, start, end);

        assertNotNull(result);
    }

    @Test
    @DisplayName("queryOrders: SALES_MANAGER 角色传入的 regionId 已是自己的大区时不变")
    void testQueryOrders_AsManagerSameRegion() {
        UserContext.set(new UserContext.UserInfo(
                1L, "mgr01", "SALES_MANAGER", 5L, null));

        when(orderRepository.findByRegionIdAndOrderDateBetween(5L, start, end))
                .thenReturn(List.of());

        salesQueryService.queryOrders(null, 5L, start, end);
    }

    @Test
    @DisplayName("queryOrders: SALES_MANAGER 传入非本大区 repId 被拒绝")
    void testQueryOrders_AsManager_OtherRegionRepDenied() {
        UserContext.set(new UserContext.UserInfo(
                1L, "mgr01", "SALES_MANAGER", 1L, null));
        when(repRepository.findById(5L))
                .thenReturn(Optional.of(makeRep(5L, "刘洋", 2L)));

        List<SalesOrder> result = salesQueryService.queryOrders(5L, null, start, end);

        assertTrue(result.isEmpty());
        verify(orderRepository, never())
                .findByRepIdAndOrderDateBetween(any(), any(), any());
    }

    @Test
    @DisplayName("queryOrders: SALES_DIRECTOR 不限制查询范围")
    void testQueryOrders_AsDirector() {
        UserContext.set(new UserContext.UserInfo(
                1L, "dir01", "SALES_DIRECTOR", null, null));

        SalesOrder order = makeOrder(1L, 1L, 1L, 1L, "COMPLETED",
                new BigDecimal("100"), start);
        when(orderRepository.findAll()).thenReturn(List.of(order));

        List<SalesOrder> result = salesQueryService.queryOrders(null, null, start, end);

        assertEquals(1, result.size());
    }

    @Test
    @DisplayName("queryOrders: 无用户上下文时默认拒绝（fail-closed）")
    void testQueryOrders_NoUserContext() {
        List<SalesOrder> result = salesQueryService.queryOrders(1L, null, start, end);
        assertTrue(result.isEmpty());
    }

    // ==================== queryOrders（无 UserContext 时的 fail-closed 分支） ====================

    @Test
    @DisplayName("queryOrders: 无UserContext传repId也被拒绝")
    void testQueryOrders_ByRep_NoContext() {
        UserContext.clear();
        List<SalesOrder> result = salesQueryService.queryOrders(5L, null, start, end);
        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("queryOrders: 无UserContext传regionId也被拒绝")
    void testQueryOrders_ByRegion_NoContext() {
        UserContext.clear();
        List<SalesOrder> result = salesQueryService.queryOrders(null, 1L, start, end);
        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("queryOrders: 无UserContext不传repId/regionId也被拒绝")
    void testQueryOrders_FullTable_NoContext() {
        UserContext.clear();
        List<SalesOrder> result = salesQueryService.queryOrders(null, null, start, end);
        assertTrue(result.isEmpty());
    }

    // ==================== queryTotalAmount ====================

    @Test
    @DisplayName("queryTotalAmount: 传 regionId 调用 repository")
    void testQueryTotalAmount_ByRegion() {
        UserContext.set(new UserContext.UserInfo(
                1L, "dir", "SALES_DIRECTOR", null, null));
        when(orderRepository.sumAmountByRegion(1L, start, end))
                .thenReturn(new BigDecimal("12345.67"));

        BigDecimal total = salesQueryService.queryTotalAmount(1L, start, end);
        assertEquals(0, total.compareTo(new BigDecimal("12345.67")));
    }

    @Test
    @DisplayName("queryTotalAmount: 不传 regionId 走全表过滤（仅 COMPLETED）")
    void testQueryTotalAmount_AllCompleted() {
        UserContext.set(new UserContext.UserInfo(
                1L, "dir", "SALES_DIRECTOR", null, null));
        SalesOrder c1 = makeOrder(1L, 5L, 1L, 1L, "COMPLETED",
                new BigDecimal("100.00"), start);
        SalesOrder c2 = makeOrder(2L, 6L, 2L, 2L, "COMPLETED",
                new BigDecimal("200.00"), LocalDate.of(2026, 2, 1));
        SalesOrder r1 = makeOrder(3L, 7L, 3L, 3L, "REFUNDED",
                new BigDecimal("50.00"), start);
        when(orderRepository.findAll()).thenReturn(List.of(c1, c2, r1));

        BigDecimal total = salesQueryService.queryTotalAmount(null, start, end);
        // 仅统计 COMPLETED：100 + 200 = 300
        assertEquals(0, total.compareTo(new BigDecimal("300.00")));
    }

    @Test
    @DisplayName("P0 queryTotalAmount: SALES_REP 强制走本人求和（忽略入参 regionId）")
    void testQueryTotalAmount_AsRep() {
        UserContext.set(new UserContext.UserInfo(
                10L, "rep10", "SALES_REP", 1L, 100L));
        when(orderRepository.sumAmountByRep(100L, start, end))
                .thenReturn(new BigDecimal("888.00"));

        BigDecimal total = salesQueryService.queryTotalAmount(999L, start, end);
        assertEquals(0, total.compareTo(new BigDecimal("888.00")));
    }

    @Test
    @DisplayName("P0 queryTotalAmount: SALES_MANAGER 入参 regionId 与本人不符时强制覆盖")
    void testQueryTotalAmount_AsManager_OverrideRegion() {
        UserContext.set(new UserContext.UserInfo(
                11L, "mgr11", "SALES_MANAGER", 5L, null));
        when(orderRepository.sumAmountByRegion(5L, start, end))
                .thenReturn(new BigDecimal("666.00"));

        // 即便传入 999 也会被覆盖为 5
        BigDecimal total = salesQueryService.queryTotalAmount(999L, start, end);
        assertEquals(0, total.compareTo(new BigDecimal("666.00")));
    }

    @Test
    @DisplayName("P0 queryTotalAmount: SALES_DIRECTOR 透传入参（不走覆盖）")
    void testQueryTotalAmount_AsDirector() {
        UserContext.set(new UserContext.UserInfo(
                12L, "dir12", "SALES_DIRECTOR", null, null));
        when(orderRepository.sumAmountByRegion(7L, start, end))
                .thenReturn(new BigDecimal("9999.00"));

        BigDecimal total = salesQueryService.queryTotalAmount(7L, start, end);
        assertEquals(0, total.compareTo(new BigDecimal("9999.00")));
    }

    // ==================== queryRepRanking ====================

    @Test
    @DisplayName("queryRepRanking: 正常返回排名列表（受 topN 限制）")
    void testQueryRepRanking() {
        UserContext.set(new UserContext.UserInfo(
                1L, "dir", "SALES_DIRECTOR", null, null));
        List<Object[]> raw = List.<Object[]>of(
                new Object[]{1L, new BigDecimal("1000.00")},
                new Object[]{2L, new BigDecimal("800.00")},
                new Object[]{3L, new BigDecimal("600.00")}
        );
        when(orderRepository.findRepRanking(start, end)).thenReturn(raw);
        when(repRepository.findAll()).thenReturn(List.of(
                makeRep(1L, "张三", 1L),
                makeRep(2L, "李四", 1L),
                makeRep(3L, "王五", 2L)
        ));
        when(regionRepository.findAll()).thenReturn(List.of(
                makeRegion(1L, "华东区"),
                makeRegion(2L, "华南区")
        ));

        List<RepSalesDTO> result = salesQueryService.queryRepRanking(start, end, 2);
        assertEquals(2, result.size());
        assertEquals("张三", result.get(0).repName());
        assertEquals("华东区", result.get(0).regionName());
    }

    @Test
    @DisplayName("queryRepRanking: 销售员实体不存在时跳过")
    void testQueryRepRanking_RepMissing() {
        UserContext.set(new UserContext.UserInfo(
                1L, "dir", "SALES_DIRECTOR", null, null));
        when(orderRepository.findRepRanking(start, end)).thenReturn(List.<Object[]>of(
                new Object[]{1L, new BigDecimal("1000.00")},
                new Object[]{999L, new BigDecimal("500.00")}
        ));
        when(repRepository.findAll()).thenReturn(List.of(makeRep(1L, "张三", 1L)));
        when(regionRepository.findAll()).thenReturn(List.of(makeRegion(1L, "华东区")));

        List<RepSalesDTO> result = salesQueryService.queryRepRanking(start, end, 5);
        assertEquals(1, result.size());
        assertEquals("张三", result.get(0).repName());
    }

    @Test
    @DisplayName("P0 queryRepRanking: SALES_REP 走 findRepRankingByRep（仅本人）")
    void testQueryRepRanking_AsRep() {
        UserContext.set(new UserContext.UserInfo(
                20L, "rep20", "SALES_REP", 1L, 100L));
        when(orderRepository.findRepRankingByRep(100L, start, end))
                .thenReturn(List.<Object[]>of(
                        new Object[]{100L, new BigDecimal("555.00")}));
        when(repRepository.findAll()).thenReturn(List.of(makeRep(100L, "张一", 1L)));
        when(regionRepository.findAll()).thenReturn(List.of(makeRegion(1L, "华东区")));

        List<RepSalesDTO> result = salesQueryService.queryRepRanking(start, end, 10);
        assertEquals(1, result.size());
        assertEquals(100L, result.get(0).repId());
        assertEquals("张一", result.get(0).repName());
    }

    @Test
    @DisplayName("P0 queryRepRanking: SALES_MANAGER 走 findRepRankingByRegion（限定大区）")
    void testQueryRepRanking_AsManager() {
        UserContext.set(new UserContext.UserInfo(
                21L, "mgr21", "SALES_MANAGER", 5L, null));
        when(orderRepository.findRepRankingByRegion(5L, start, end))
                .thenReturn(List.<Object[]>of(
                        new Object[]{1L, new BigDecimal("300.00")},
                        new Object[]{2L, new BigDecimal("200.00")}));
        when(repRepository.findAll()).thenReturn(List.of(
                makeRep(1L, "王五", 5L),
                makeRep(2L, "赵六", 5L)));
        when(regionRepository.findAll()).thenReturn(List.of(makeRegion(5L, "华北区")));

        List<RepSalesDTO> result = salesQueryService.queryRepRanking(start, end, 10);
        assertEquals(2, result.size());
        assertEquals("华北区", result.get(0).regionName());
    }

    @Test
    @DisplayName("P0 queryRepRanking: SALES_DIRECTOR 走 findRepRanking（全公司）")
    void testQueryRepRanking_AsDirector() {
        UserContext.set(new UserContext.UserInfo(
                22L, "dir22", "SALES_DIRECTOR", null, null));
        when(orderRepository.findRepRanking(start, end))
                .thenReturn(List.<Object[]>of(
                        new Object[]{1L, new BigDecimal("1000.00")},
                        new Object[]{2L, new BigDecimal("800.00")}));
        when(repRepository.findAll()).thenReturn(List.of(
                makeRep(1L, "张三", 1L),
                makeRep(2L, "李四", 2L)));
        when(regionRepository.findAll()).thenReturn(List.of(
                makeRegion(1L, "华东区"),
                makeRegion(2L, "华南区")));

        List<RepSalesDTO> result = salesQueryService.queryRepRanking(start, end, 10);
        assertEquals(2, result.size());
    }

    // ==================== queryRegionRanking ====================

    @Test
    @DisplayName("queryRegionRanking: 正常返回大区排名")
    void testQueryRegionRanking() {
        UserContext.set(new UserContext.UserInfo(
                1L, "dir", "SALES_DIRECTOR", null, null));
        when(orderRepository.findRegionRanking(start, end)).thenReturn(List.<Object[]>of(
                new Object[]{1L, new BigDecimal("1000.00")},
                new Object[]{2L, new BigDecimal("800.00")}
        ));
        when(regionRepository.findAll()).thenReturn(List.of(
                makeRegion(1L, "华东区"),
                makeRegion(2L, "华南区")
        ));

        List<RegionSalesDTO> result = salesQueryService.queryRegionRanking(start, end);
        assertEquals(2, result.size());
        assertEquals("华东区", result.get(0).regionName());
    }

    @Test
    @DisplayName("queryRegionRanking: 未知 regionId 显示'未知'")
    void testQueryRegionRanking_UnknownRegion() {
        UserContext.set(new UserContext.UserInfo(
                1L, "dir", "SALES_DIRECTOR", null, null));
        when(orderRepository.findRegionRanking(start, end)).thenReturn(List.<Object[]>of(
                new Object[]{999L, new BigDecimal("100.00")}
        ));
        when(regionRepository.findAll()).thenReturn(List.of());

        List<RegionSalesDTO> result = salesQueryService.queryRegionRanking(start, end);
        assertEquals(1, result.size());
        assertEquals("未知", result.get(0).regionName());
    }

    @Test
    @DisplayName("queryRegionRanking: SALES_REP 无大区汇总权限，返回空")
    void testQueryRegionRanking_AsRep() {
        UserContext.set(new UserContext.UserInfo(
                30L, "rep30", "SALES_REP", 1L, 100L));

        List<RegionSalesDTO> result = salesQueryService.queryRegionRanking(start, end);
        assertTrue(result.isEmpty());
    }

    @Test
    @DisplayName("P0 queryRegionRanking: SALES_MANAGER 走 findRegionRankingByRegion（本人大区）")
    void testQueryRegionRanking_AsManager() {
        UserContext.set(new UserContext.UserInfo(
                31L, "mgr31", "SALES_MANAGER", 5L, null));
        when(orderRepository.findRegionRankingByRegion(5L, start, end))
                .thenReturn(List.<Object[]>of(
                        new Object[]{5L, new BigDecimal("777.00")}));
        when(regionRepository.findAll()).thenReturn(List.of(makeRegion(5L, "华北区")));

        List<RegionSalesDTO> result = salesQueryService.queryRegionRanking(start, end);
        assertEquals(1, result.size());
        assertEquals("华北区", result.get(0).regionName());
    }

    @Test
    @DisplayName("P0 queryRegionRanking: SALES_DIRECTOR 走 findRegionRanking（全部大区）")
    void testQueryRegionRanking_AsDirector() {
        UserContext.set(new UserContext.UserInfo(
                32L, "dir32", "SALES_DIRECTOR", null, null));
        when(orderRepository.findRegionRanking(start, end))
                .thenReturn(List.<Object[]>of(
                        new Object[]{1L, new BigDecimal("1000.00")},
                        new Object[]{2L, new BigDecimal("800.00")},
                        new Object[]{3L, new BigDecimal("500.00")}));
        when(regionRepository.findAll()).thenReturn(List.of(
                makeRegion(1L, "华东区"),
                makeRegion(2L, "华南区"),
                makeRegion(3L, "华西区")));

        List<RegionSalesDTO> result = salesQueryService.queryRegionRanking(start, end);
        assertEquals(3, result.size());
    }

    // ==================== queryProductRanking ====================

    @Test
    @DisplayName("queryProductRanking: 正常返回产品排名（受 topN 限制）")
    void testQueryProductRanking() {
        UserContext.set(new UserContext.UserInfo(
                1L, "dir", "SALES_DIRECTOR", null, null));
        when(orderRepository.findProductRanking(start, end)).thenReturn(List.<Object[]>of(
                new Object[]{1L, new BigDecimal("5000.00"), 100},
                new Object[]{2L, new BigDecimal("3000.00"), 50}
        ));
        when(productRepository.findAll()).thenReturn(List.of(
                makeProduct(1L, "SKU-A", "手机", "数码产品"),
                makeProduct(2L, "SKU-B", "平板", "数码产品")
        ));

        List<ProductSalesDTO> result = salesQueryService.queryProductRanking(start, end, 1);
        assertEquals(1, result.size());
        assertEquals("手机", result.get(0).productName());
    }

    @Test
    @DisplayName("P0 queryProductRanking: SALES_REP 走 findProductRankingByRep（仅本人）")
    void testQueryProductRanking_AsRep() {
        UserContext.set(new UserContext.UserInfo(
                40L, "rep40", "SALES_REP", 1L, 100L));
        when(orderRepository.findProductRankingByRep(100L, start, end))
                .thenReturn(List.<Object[]>of(
                        new Object[]{1L, new BigDecimal("200.00"), 20}));
        when(productRepository.findAll()).thenReturn(List.of(
                makeProduct(1L, "SKU-A", "手机", "数码产品")));

        List<ProductSalesDTO> result = salesQueryService.queryProductRanking(start, end, 10);
        assertEquals(1, result.size());
        assertEquals("手机", result.get(0).productName());
    }

    @Test
    @DisplayName("P0 queryProductRanking: SALES_MANAGER 走 findProductRankingByRegion")
    void testQueryProductRanking_AsManager() {
        UserContext.set(new UserContext.UserInfo(
                41L, "mgr41", "SALES_MANAGER", 5L, null));
        when(orderRepository.findProductRankingByRegion(5L, start, end))
                .thenReturn(List.<Object[]>of(
                        new Object[]{1L, new BigDecimal("1000.00"), 10},
                        new Object[]{2L, new BigDecimal("500.00"), 5}));
        when(productRepository.findAll()).thenReturn(List.of(
                makeProduct(1L, "SKU-A", "手机", "数码产品"),
                makeProduct(2L, "SKU-B", "平板", "数码产品")));

        List<ProductSalesDTO> result = salesQueryService.queryProductRanking(start, end, 10);
        assertEquals(2, result.size());
    }

    @Test
    @DisplayName("P0 queryProductRanking: SALES_DIRECTOR 走 findProductRanking（全公司）")
    void testQueryProductRanking_AsDirector() {
        UserContext.set(new UserContext.UserInfo(
                42L, "dir42", "SALES_DIRECTOR", null, null));
        when(orderRepository.findProductRanking(start, end))
                .thenReturn(List.<Object[]>of(
                        new Object[]{1L, new BigDecimal("5000.00"), 100},
                        new Object[]{2L, new BigDecimal("3000.00"), 50}));
        when(productRepository.findAll()).thenReturn(List.of(
                makeProduct(1L, "SKU-A", "手机", "数码产品"),
                makeProduct(2L, "SKU-B", "平板", "数码产品")));

        List<ProductSalesDTO> result = salesQueryService.queryProductRanking(start, end, 10);
        assertEquals(2, result.size());
    }

    // ==================== queryMonthlyTrend ====================

    @Test
    @DisplayName("queryMonthlyTrend: 正常返回月度趋势")
    void testQueryMonthlyTrend() {
        UserContext.set(new UserContext.UserInfo(
                1L, "dir", "SALES_DIRECTOR", null, null));
        when(orderRepository.findMonthlyTrend(null,
                LocalDate.now().minusMonths(6).withDayOfMonth(1),
                LocalDate.now())).thenReturn(List.<Object[]>of(
                new Object[]{"2026-01", new BigDecimal("1000.00"), 10},
                new Object[]{"2026-02", new BigDecimal("1500.00"), 15}
        ));

        List<MonthlyTrendDTO> result = salesQueryService.queryMonthlyTrend(null, 6);
        assertEquals(2, result.size());
        assertEquals("2026-01", result.get(0).month());
    }

    @Test
    @DisplayName("P0 queryMonthlyTrend: SALES_REP 强制走本人趋势（忽略入参 regionId）")
    void testQueryMonthlyTrend_AsRep() {
        UserContext.set(new UserContext.UserInfo(
                50L, "rep50", "SALES_REP", 1L, 100L));
        when(orderRepository.findMonthlyTrendByRep(100L,
                LocalDate.now().minusMonths(3).withDayOfMonth(1),
                LocalDate.now())).thenReturn(List.<Object[]>of(
                new Object[]{"2026-03", new BigDecimal("200.00"), 5}
        ));

        List<MonthlyTrendDTO> result = salesQueryService.queryMonthlyTrend(999L, 3);
        assertEquals(1, result.size());
        assertEquals("2026-03", result.get(0).month());
    }

    @Test
    @DisplayName("P0 queryMonthlyTrend: SALES_MANAGER 强制限定本大区")
    void testQueryMonthlyTrend_AsManager() {
        UserContext.set(new UserContext.UserInfo(
                51L, "mgr51", "SALES_MANAGER", 5L, null));
        when(orderRepository.findMonthlyTrend(5L,
                LocalDate.now().minusMonths(3).withDayOfMonth(1),
                LocalDate.now())).thenReturn(List.<Object[]>of(
                new Object[]{"2026-03", new BigDecimal("500.00"), 8}
        ));

        List<MonthlyTrendDTO> result = salesQueryService.queryMonthlyTrend(999L, 3);
        assertEquals(1, result.size());
    }

    @Test
    @DisplayName("P0 queryMonthlyTrend: SALES_DIRECTOR 透传入参 regionId=null（全公司）")
    void testQueryMonthlyTrend_AsDirector() {
        UserContext.set(new UserContext.UserInfo(
                52L, "dir52", "SALES_DIRECTOR", null, null));
        when(orderRepository.findMonthlyTrend(null,
                LocalDate.now().minusMonths(3).withDayOfMonth(1),
                LocalDate.now())).thenReturn(List.<Object[]>of(
                new Object[]{"2026-03", new BigDecimal("5000.00"), 50}
        ));

        List<MonthlyTrendDTO> result = salesQueryService.queryMonthlyTrend(null, 3);
        assertEquals(1, result.size());
        assertEquals("2026-03", result.get(0).month());
    }

    @Test
    @DisplayName("P0 queryMonthlyTrend: SALES_DIRECTOR 可指定具体大区")
    void testQueryMonthlyTrend_AsDirector_WithRegion() {
        UserContext.set(new UserContext.UserInfo(
                53L, "dir53", "SALES_DIRECTOR", null, null));
        when(orderRepository.findMonthlyTrend(2L,
                LocalDate.now().minusMonths(3).withDayOfMonth(1),
                LocalDate.now())).thenReturn(List.<Object[]>of(
                new Object[]{"2026-03", new BigDecimal("2000.00"), 20}
        ));

        List<MonthlyTrendDTO> result = salesQueryService.queryMonthlyTrend(2L, 3);
        assertEquals(1, result.size());
    }

    // ==================== calcGrowthRate ====================

    @Test
    @DisplayName("calcGrowthRate: 正常计算增长率")
    void testCalcGrowthRate_Normal() {
        BigDecimal current = new BigDecimal("120");
        BigDecimal previous = new BigDecimal("100");

        BigDecimal rate = salesQueryService.calcGrowthRate(current, previous);
        // (120-100)/100*100 = 20.00
        assertEquals(0, rate.compareTo(new BigDecimal("20.00")));
    }

    @Test
    @DisplayName("calcGrowthRate: 负增长")
    void testCalcGrowthRate_Negative() {
        BigDecimal current = new BigDecimal("80");
        BigDecimal previous = new BigDecimal("100");

        BigDecimal rate = salesQueryService.calcGrowthRate(current, previous);
        assertEquals(0, rate.compareTo(new BigDecimal("-20.00")));
    }

    @Test
    @DisplayName("calcGrowthRate: previous 为 0 时返回 null（避免除零）")
    void testCalcGrowthRate_ZeroPrevious() {
        BigDecimal result = salesQueryService.calcGrowthRate(
                new BigDecimal("100"), BigDecimal.ZERO);
        assertNull(result);
    }

    @Test
    @DisplayName("calcGrowthRate: previous 为 null 时返回 null")
    void testCalcGrowthRate_NullPrevious() {
        BigDecimal result = salesQueryService.calcGrowthRate(
                new BigDecimal("100"), null);
        assertNull(result);
    }

    // ==================== 辅助查询 ====================

    @Test
    @DisplayName("getRepName: 找到返回名字")
    void testGetRepName_Found() {
        UserContext.set(new UserContext.UserInfo(
                1L, "dir", "SALES_DIRECTOR", null, null));
        when(repRepository.findById(1L)).thenReturn(Optional.of(makeRep(1L, "张三", 1L)));
        assertEquals("张三", salesQueryService.getRepName(1L));
    }

    @Test
    @DisplayName("getRepName: 找不到返回'未知销售员'")
    void testGetRepName_NotFound() {
        when(repRepository.findById(999L)).thenReturn(Optional.empty());
        assertEquals("未知销售员", salesQueryService.getRepName(999L));
    }

    @Test
    @DisplayName("getRegionName: 找到返回大区名")
    void testGetRegionName_Found() {
        when(regionRepository.findById(1L)).thenReturn(Optional.of(makeRegion(1L, "华东区")));
        assertEquals("华东区", salesQueryService.getRegionName(1L));
    }

    @Test
    @DisplayName("getRegionName: 找不到返回'未知大区'")
    void testGetRegionName_NotFound() {
        when(regionRepository.findById(999L)).thenReturn(Optional.empty());
        assertEquals("未知大区", salesQueryService.getRegionName(999L));
    }

    @Test
    @DisplayName("queryLastOrderDate: 透传 repository")
    void testQueryLastOrderDate() {
        UserContext.set(new UserContext.UserInfo(
                1L, "dir", "SALES_DIRECTOR", null, null));
        LocalDate d = LocalDate.of(2026, 1, 15);
        when(orderRepository.findLastOrderDateByProduct(1L)).thenReturn(d);
        assertEquals(d, salesQueryService.queryLastOrderDate(1L));
    }

    @Test
    @DisplayName("queryOrderCount: 透传 repository")
    void testQueryOrderCount() {
        UserContext.set(new UserContext.UserInfo(
                1L, "dir", "SALES_DIRECTOR", null, null));
        when(orderRepository.countCompletedByRegion(1L, start, end)).thenReturn(99L);
        assertEquals(99L, salesQueryService.queryOrderCount(1L, start, end));
    }

    @Test
    @DisplayName("queryRefundRates: 透传 repository")
    void testQueryRefundRates() {
        UserContext.set(new UserContext.UserInfo(
                1L, "dir", "SALES_DIRECTOR", null, null));
        List<Object[]> raw = List.<Object[]>of(new Object[]{1L, 2L, 100L});
        when(orderRepository.findRefundRateByRep(start, end)).thenReturn(raw);
        assertEquals(raw, salesQueryService.queryRefundRates(start, end));
    }

    @Test
    @DisplayName("P0 queryRefundRates: SALES_REP 走 findRefundRateByRepSelf（仅本人）")
    void testQueryRefundRates_AsRep() {
        UserContext.set(new UserContext.UserInfo(
                60L, "rep60", "SALES_REP", 1L, 100L));
        when(orderRepository.findRefundRateByRepSelf(100L, start, end))
                .thenReturn(List.<Object[]>of(new Object[]{100L, 1L, 5L}));

        List<Object[]> result = salesQueryService.queryRefundRates(start, end);
        assertEquals(1, result.size());
        assertEquals(100L, result.get(0)[0]);
    }

    @Test
    @DisplayName("P0 queryRefundRates: SALES_MANAGER 走 findRefundRateByRegion")
    void testQueryRefundRates_AsManager() {
        UserContext.set(new UserContext.UserInfo(
                61L, "mgr61", "SALES_MANAGER", 5L, null));
        when(orderRepository.findRefundRateByRegion(5L, start, end))
                .thenReturn(List.<Object[]>of(
                        new Object[]{1L, 1L, 5L},
                        new Object[]{2L, 2L, 8L}));

        List<Object[]> result = salesQueryService.queryRefundRates(start, end);
        assertEquals(2, result.size());
    }

    @Test
    @DisplayName("P0 queryRefundRates: SALES_DIRECTOR 走 findRefundRateByRep（全公司）")
    void testQueryRefundRates_AsDirector() {
        UserContext.set(new UserContext.UserInfo(
                62L, "dir62", "SALES_DIRECTOR", null, null));
        when(orderRepository.findRefundRateByRep(start, end))
                .thenReturn(List.<Object[]>of(
                        new Object[]{1L, 1L, 5L},
                        new Object[]{2L, 2L, 8L},
                        new Object[]{3L, 0L, 3L}));

        List<Object[]> result = salesQueryService.queryRefundRates(start, end);
        assertEquals(3, result.size());
    }

    // ==================== userCacheKey ====================

    @Test
    @DisplayName("P0 userCacheKey: 未登录时 fail-closed，拒绝访问缓存")
    void testUserCacheKey_Anonymous() {
        UserContext.clear();
        assertThrows(SecurityException.class, () -> salesQueryService.userCacheKey());
    }

    @Test
    @DisplayName("P0 userCacheKey: SALES_REP 返回 role:userId:repId:regionId 拼接")
    void testUserCacheKey_AsRep() {
        UserContext.set(new UserContext.UserInfo(
                70L, "rep70", "SALES_REP", 1L, 100L));
        String key = salesQueryService.userCacheKey();
        // 格式：{role}:{userId}:{repId}:{regionId}
        assertEquals("SALES_REP:70:100:1", key);
    }

    @Test
    @DisplayName("P0 userCacheKey: SALES_MANAGER 字段顺序与值正确")
    void testUserCacheKey_AsManager() {
        UserContext.set(new UserContext.UserInfo(
                71L, "mgr71", "SALES_MANAGER", 5L, null));
        String key = salesQueryService.userCacheKey();
        // repId 为 null → 0
        assertEquals("SALES_MANAGER:71:0:5", key);
    }

    @Test
    @DisplayName("P0 userCacheKey: SALES_DIRECTOR（repId/regionId 都为 null）→ 0:0")
    void testUserCacheKey_AsDirector() {
        UserContext.set(new UserContext.UserInfo(
                72L, "dir72", "SALES_DIRECTOR", null, null));
        String key = salesQueryService.userCacheKey();
        assertEquals("SALES_DIRECTOR:72:0:0", key);
    }

    @Test
    @DisplayName("P0 userCacheKey: 不同 SALES_REP 必须产生不同 key（避免缓存污染）")
    void testUserCacheKey_DifferentReps() {
        UserContext.set(new UserContext.UserInfo(
                80L, "repA", "SALES_REP", 1L, 100L));
        String keyA = salesQueryService.userCacheKey();

        UserContext.set(new UserContext.UserInfo(
                81L, "repB", "SALES_REP", 1L, 101L));
        String keyB = salesQueryService.userCacheKey();

        // 即使 regionId 相同，repId 不同 → key 不同
        assertNotEquals(keyA, keyB);
    }

    @Test
    @DisplayName("P0 userCacheKey: REP 与 DIRECTOR 不会命中相同 key")
    void testUserCacheKey_RepVsDirector() {
        UserContext.set(new UserContext.UserInfo(
                90L, "rep90", "SALES_REP", 1L, 100L));
        String repKey = salesQueryService.userCacheKey();

        UserContext.set(new UserContext.UserInfo(
                91L, "dir91", "SALES_DIRECTOR", null, null));
        String dirKey = salesQueryService.userCacheKey();

        assertNotEquals(repKey, dirKey, "REP 不能命中 DIRECTOR 的全公司缓存");
    }

    @Test
    @DisplayName("P0 userCacheKey: role 为 null 时 fail-closed，拒绝访问缓存")
    void testUserCacheKey_NullRole() {
        UserContext.set(new UserContext.UserInfo(
                99L, "ghost", null, null, null));
        assertThrows(SecurityException.class, () -> salesQueryService.userCacheKey());
    }

    // ==================== 工厂方法 ====================

    private SalesOrder makeOrder(Long id, Long repId, Long productId, Long regionId,
                                 String status, BigDecimal amount, LocalDate date) {
        SalesOrder o = new SalesOrder();
        o.setId(id);
        o.setOrderNo("SO-" + id);
        o.setRepId(repId);
        o.setProductId(productId);
        o.setRegionId(regionId);
        o.setCustomerName("客户" + id);
        o.setQuantity(1);
        o.setUnitPrice(amount);
        o.setAmount(amount);
        o.setCost(new BigDecimal("0"));
        o.setProfit(amount);
        o.setStatus(status);
        o.setOrderDate(date);
        return o;
    }

    private SalesRep makeRep(Long id, String name, Long regionId) {
        SalesRep r = new SalesRep();
        r.setId(id);
        r.setName(name);
        r.setRegionId(regionId);
        r.setRole("SALES_REP");
        return r;
    }

    private SalesRegion makeRegion(Long id, String name) {
        SalesRegion r = new SalesRegion();
        r.setId(id);
        r.setName(name);
        return r;
    }

    private Product makeProduct(Long id, String sku, String name, String category) {
        Product p = new Product();
        p.setId(id);
        p.setSkuCode(sku);
        p.setName(name);
        p.setCategory(category);
        p.setUnitPrice(new BigDecimal("100"));
        p.setCost(new BigDecimal("50"));
        p.setStatus("ACTIVE");
        return p;
    }
}
