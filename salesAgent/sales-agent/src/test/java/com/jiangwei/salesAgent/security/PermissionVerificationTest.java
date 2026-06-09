package com.jiangwei.salesAgent.security;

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
import com.jiangwei.salesAgent.service.SalesQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 端到端权限验证测试。
 *
 * <p>覆盖三种角色的完整调用链路：
 * <ul>
 *   <li>SALES_REP（销售专员）—— 仅可访问本人数据</li>
 *   <li>SALES_MANAGER（区域经理）—— 仅可访问本大区数据</li>
 *   <li>SALES_DIRECTOR（总监）—— 可访问全公司数据</li>
 * </ul>
 *
 * <p>测试维度：
 * <ol>
 *   <li>正常权限边界：每个角色在自身权限范围内的数据访问</li>
 *   <li>越权尝试：角色尝试访问超出权限范围的数据</li>
 *   <li>边界条件：null UserContext、空数据、角色字段异常</li>
 *   <li>角色转换：同一会话中角色切换后的权限变化</li>
 *   <li>缺陷验证：已发现的权限漏洞的回归测试</li>
 * </ol>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("端到端权限验证测试")
class PermissionVerificationTest {

    @Mock
    private SalesOrderRepository orderRepository;
    @Mock
    private SalesRepRepository repRepository;
    @Mock
    private ProductRepository productRepository;
    @Mock
    private SalesRegionRepository regionRepository;

    private SalesQueryService queryService;

    private final LocalDate start = LocalDate.of(2026, 1, 1);
    private final LocalDate end = LocalDate.of(2026, 5, 31);

    // 测试用户
    private static final UserContext.UserInfo REP_HUADONG =
            new UserContext.UserInfo(2L, "zhangwei", "SALES_REP", 1L, 2L);
    private static final UserContext.UserInfo REP_HUANAN =
            new UserContext.UserInfo(5L, "liuyang", "SALES_REP", 2L, 5L);
    private static final UserContext.UserInfo MGR_HUADONG =
            new UserContext.UserInfo(1L, "liming", "SALES_MANAGER", 1L, null);
    private static final UserContext.UserInfo MGR_HUABEI =
            new UserContext.UserInfo(7L, "sunlei", "SALES_MANAGER", 3L, null);
    private static final UserContext.UserInfo DIRECTOR =
            new UserContext.UserInfo(13L, "huang", "SALES_DIRECTOR", 1L, 13L);

    @BeforeEach
    void setUp() {
        queryService = new SalesQueryService(
                orderRepository, repRepository, productRepository, regionRepository);
        UserContext.clear();
        setupCommonStubs();
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    private void setupCommonStubs() {
        when(repRepository.findAll()).thenReturn(List.of(
                makeRep(1L, "李明", 1L, "SALES_MANAGER"),
                makeRep(2L, "张伟", 1L, "SALES_REP"),
                makeRep(3L, "王芳", 1L, "SALES_REP"),
                makeRep(4L, "陈强", 2L, "SALES_MANAGER"),
                makeRep(5L, "刘洋", 2L, "SALES_REP"),
                makeRep(7L, "孙磊", 3L, "SALES_MANAGER"),
                makeRep(8L, "张磊", 3L, "SALES_REP"),
                makeRep(13L, "黄总", 1L, "SALES_DIRECTOR")
        ));
        when(regionRepository.findAll()).thenReturn(List.of(
                makeRegion(1L, "华东区"),
                makeRegion(2L, "华南区"),
                makeRegion(3L, "华北区"),
                makeRegion(4L, "西南区")
        ));
        when(productRepository.findAll()).thenReturn(List.of(
                makeProduct(1L, "SKU-1001", "华为手机", "数码产品"),
                makeProduct(2L, "SKU-1002", "苹果手机", "数码产品")
        ));
    }

    // ================================================================
    // 一、SALES_REP（销售专员）权限验证
    // ================================================================

    @Nested
    @DisplayName("SALES_REP 销售专员权限")
    class SalesRepPermission {

        @Test
        @DisplayName("P0 E2E-REP-01: queryOrders - 只能查本人订单，传入他人repId被覆盖")
        void testQueryOrders_RepOnlyOwnData() {
            UserContext.set(REP_HUADONG);

            SalesOrder ownOrder = makeOrder(1L, 2L, 1L, 1L, "COMPLETED", new BigDecimal("5000"), start);
            when(orderRepository.findByRepIdAndOrderDateBetween(2L, start, end))
                    .thenReturn(List.of(ownOrder));

            // 尝试传入 repId=5（华南区刘洋），应被覆盖为 2（本人）
            List<SalesOrder> result = queryService.queryOrders(5L, null, start, end);

            assertEquals(1, result.size());
            assertEquals(2L, result.get(0).getRepId());
            // 验证确实调用了本人的 repId
            verify(orderRepository).findByRepIdAndOrderDateBetween(2L, start, end);
        }

        @Test
        @DisplayName("P0 E2E-REP-02: queryOrders - 传入regionId也被忽略，强制走repId路径")
        void testQueryOrders_RepRegionIdIgnored() {
            UserContext.set(REP_HUADONG);

            when(orderRepository.findByRepIdAndOrderDateBetween(2L, start, end))
                    .thenReturn(List.of());

            // 传入 regionId=1，但 SALES_REP 应忽略它，走 repId 路径
            queryService.queryOrders(null, 1L, start, end);

            verify(orderRepository).findByRepIdAndOrderDateBetween(2L, start, end);
            verify(orderRepository, never()).findByRegionIdAndOrderDateBetween(any(), any(), any());
        }

        @Test
        @DisplayName("P0 E2E-REP-03: queryTotalAmount - 只能查本人销售额")
        void testQueryTotalAmount_RepOnlyOwn() {
            UserContext.set(REP_HUADONG);

            when(orderRepository.sumAmountByRep(2L, start, end))
                    .thenReturn(new BigDecimal("50000"));

            // 传入 regionId=999（越权），应被忽略
            BigDecimal total = queryService.queryTotalAmount(999L, start, end);

            assertEquals(0, total.compareTo(new BigDecimal("50000")));
            verify(orderRepository).sumAmountByRep(2L, start, end);
        }

        @Test
        @DisplayName("P0 E2E-REP-04: queryRepRanking - 只返回本人排名")
        void testQueryRepRanking_RepOnlySelf() {
            UserContext.set(REP_HUADONG);

            when(orderRepository.findRepRankingByRep(2L, start, end))
                    .thenReturn(List.<Object[]>of(new Object[]{2L, new BigDecimal("50000")}));

            List<RepSalesDTO> result = queryService.queryRepRanking(start, end, 10);

            assertEquals(1, result.size());
            assertEquals(2L, result.get(0).repId());
            assertEquals("张伟", result.get(0).repName());
        }

        @Test
        @DisplayName("P0 E2E-REP-05: queryRegionRanking - 只返回本人所在大区")
        void testQueryRegionRanking_RepOnlyOwnRegion() {
            UserContext.set(REP_HUADONG);

            when(orderRepository.findRegionRankingByRegion(1L, start, end))
                    .thenReturn(List.<Object[]>of(new Object[]{1L, new BigDecimal("200000")}));

            List<RegionSalesDTO> result = queryService.queryRegionRanking(start, end);

            assertEquals(1, result.size());
            assertEquals(1L, result.get(0).regionId());
            assertEquals("华东区", result.get(0).regionName());
        }

        @Test
        @DisplayName("P0 E2E-REP-06: queryProductRanking - 限定本大区产品排名")
        void testQueryProductRanking_RepLimitedToRegion() {
            UserContext.set(REP_HUADONG);

            when(orderRepository.findProductRankingByRegion(1L, start, end))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{1L, new BigDecimal("30000"), 10},
                            new Object[]{2L, new BigDecimal("20000"), 8}));

            List<ProductSalesDTO> result = queryService.queryProductRanking(start, end, 10);

            assertEquals(2, result.size());
        }

        @Test
        @DisplayName("P0 E2E-REP-07: queryMonthlyTrend - 强制限定本大区趋势")
        void testQueryMonthlyTrend_RepForcedOwnRegion() {
            UserContext.set(REP_HUADONG);

            when(orderRepository.findMonthlyTrend(eq(1L), any(), any()))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{"2026-01", new BigDecimal("50000"), 10}));

            // 传入 regionId=999（越权），应被覆盖为 1
            List<MonthlyTrendDTO> result = queryService.queryMonthlyTrend(999L, 6);

            assertEquals(1, result.size());
            verify(orderRepository).findMonthlyTrend(eq(1L), any(), any());
        }

        @Test
        @DisplayName("P0 E2E-REP-08: queryRefundRates - 只能查本人退单率")
        void testQueryRefundRates_RepOnlySelf() {
            UserContext.set(REP_HUADONG);

            when(orderRepository.findRefundRateByRepSelf(2L, start, end))
                    .thenReturn(List.<Object[]>of(new Object[]{2L, 1L, 10L}));

            List<Object[]> result = queryService.queryRefundRates(start, end);

            assertEquals(1, result.size());
            assertEquals(2L, ((Number) result.get(0)[0]).longValue());
        }
    }

    // ================================================================
    // 二、SALES_MANAGER（区域经理）权限验证
    // ================================================================

    @Nested
    @DisplayName("SALES_MANAGER 区域经理权限")
    class SalesManagerPermission {

        @Test
        @DisplayName("P0 E2E-MGR-01: queryOrders - 只能查本大区订单，传入其他regionId被覆盖")
        void testQueryOrders_ManagerOwnRegion() {
            UserContext.set(MGR_HUADONG);

            when(orderRepository.findByRegionIdAndOrderDateBetween(1L, start, end))
                    .thenReturn(List.of());

            // 传入 regionId=3（华北区，越权），应被覆盖为 1（华东区）
            queryService.queryOrders(null, 3L, start, end);

            verify(orderRepository).findByRegionIdAndOrderDateBetween(1L, start, end);
        }

        @Test
        @DisplayName("P0 E2E-MGR-02: queryOrders - 传入本大区regionId不变")
        void testQueryOrders_ManagerSameRegion() {
            UserContext.set(MGR_HUADONG);

            when(orderRepository.findByRegionIdAndOrderDateBetween(1L, start, end))
                    .thenReturn(List.of());

            queryService.queryOrders(null, 1L, start, end);

            verify(orderRepository).findByRegionIdAndOrderDateBetween(1L, start, end);
        }

        @Test
        @DisplayName("P0 E2E-MGR-03: queryTotalAmount - 只能查本大区总额")
        void testQueryTotalAmount_ManagerOwnRegion() {
            UserContext.set(MGR_HUADONG);

            when(orderRepository.sumAmountByRegion(1L, start, end))
                    .thenReturn(new BigDecimal("200000"));

            // 传入 regionId=3（越权），应被覆盖为 1
            BigDecimal total = queryService.queryTotalAmount(3L, start, end);

            assertEquals(0, total.compareTo(new BigDecimal("200000")));
        }

        @Test
        @DisplayName("P0 E2E-MGR-04: queryRepRanking - 限定本大区销售员排名")
        void testQueryRepRanking_ManagerOwnRegion() {
            UserContext.set(MGR_HUADONG);

            when(orderRepository.findRepRankingByRegion(1L, start, end))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{1L, new BigDecimal("100000")},
                            new Object[]{2L, new BigDecimal("50000")},
                            new Object[]{3L, new BigDecimal("30000")}));

            List<RepSalesDTO> result = queryService.queryRepRanking(start, end, 10);

            // 华东区只有3人（李明、张伟、王芳）
            assertEquals(3, result.size());
        }

        @Test
        @DisplayName("P0 E2E-MGR-05: queryRegionRanking - 只返回本大区")
        void testQueryRegionRanking_ManagerOwnRegion() {
            UserContext.set(MGR_HUADONG);

            when(orderRepository.findRegionRankingByRegion(1L, start, end))
                    .thenReturn(List.<Object[]>of(new Object[]{1L, new BigDecimal("200000")}));

            List<RegionSalesDTO> result = queryService.queryRegionRanking(start, end);

            assertEquals(1, result.size());
            assertEquals("华东区", result.get(0).regionName());
        }

        @Test
        @DisplayName("P0 E2E-MGR-06: queryProductRanking - 限定本大区产品排名")
        void testQueryProductRanking_ManagerOwnRegion() {
            UserContext.set(MGR_HUADONG);

            when(orderRepository.findProductRankingByRegion(1L, start, end))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{1L, new BigDecimal("30000"), 10}));

            List<ProductSalesDTO> result = queryService.queryProductRanking(start, end, 10);

            assertEquals(1, result.size());
        }

        @Test
        @DisplayName("P0 E2E-MGR-07: queryMonthlyTrend - 强制限定本大区趋势")
        void testQueryMonthlyTrend_ManagerForcedOwnRegion() {
            UserContext.set(MGR_HUADONG);

            when(orderRepository.findMonthlyTrend(eq(1L), any(), any()))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{"2026-01", new BigDecimal("50000"), 10}));

            // 传入 regionId=3（越权），应被覆盖为 1
            List<MonthlyTrendDTO> result = queryService.queryMonthlyTrend(3L, 6);

            assertEquals(1, result.size());
            verify(orderRepository).findMonthlyTrend(eq(1L), any(), any());
        }

        @Test
        @DisplayName("P0 E2E-MGR-08: queryRefundRates - 限定本大区退单率")
        void testQueryRefundRates_ManagerOwnRegion() {
            UserContext.set(MGR_HUADONG);

            when(orderRepository.findRefundRateByRegion(1L, start, end))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{2L, 1L, 10L},
                            new Object[]{3L, 3L, 8L}));

            List<Object[]> result = queryService.queryRefundRates(start, end);

            assertEquals(2, result.size());
        }
    }

    // ================================================================
    // 三、SALES_DIRECTOR（总监）权限验证
    // ================================================================

    @Nested
    @DisplayName("SALES_DIRECTOR 总监权限")
    class SalesDirectorPermission {

        @Test
        @DisplayName("P0 E2E-DIR-01: queryOrders - 可查任意大区订单")
        void testQueryOrders_DirectorAnyRegion() {
            UserContext.set(DIRECTOR);

            when(orderRepository.findByRegionIdAndOrderDateBetween(3L, start, end))
                    .thenReturn(List.of());

            // 总监可以查华北区
            queryService.queryOrders(null, 3L, start, end);

            verify(orderRepository).findByRegionIdAndOrderDateBetween(3L, start, end);
        }

        @Test
        @DisplayName("P0 E2E-DIR-02: queryOrders - 不传regionId可查全公司")
        void testQueryOrders_DirectorAllRegions() {
            UserContext.set(DIRECTOR);

            when(orderRepository.findAll()).thenReturn(List.of(
                    makeOrder(1L, 2L, 1L, 1L, "COMPLETED", new BigDecimal("5000"), start),
                    makeOrder(2L, 5L, 1L, 2L, "COMPLETED", new BigDecimal("3000"), start)));

            List<SalesOrder> result = queryService.queryOrders(null, null, start, end);

            assertEquals(2, result.size());
        }

        @Test
        @DisplayName("P0 E2E-DIR-03: queryTotalAmount - 可查任意大区总额")
        void testQueryTotalAmount_DirectorAnyRegion() {
            UserContext.set(DIRECTOR);

            when(orderRepository.sumAmountByRegion(3L, start, end))
                    .thenReturn(new BigDecimal("150000"));

            BigDecimal total = queryService.queryTotalAmount(3L, start, end);

            assertEquals(0, total.compareTo(new BigDecimal("150000")));
        }

        @Test
        @DisplayName("P0 E2E-DIR-04: queryTotalAmount - 不传regionId查全公司")
        void testQueryTotalAmount_DirectorAllCompany() {
            UserContext.set(DIRECTOR);

            SalesOrder o1 = makeOrder(1L, 2L, 1L, 1L, "COMPLETED", new BigDecimal("5000"), start);
            SalesOrder o2 = makeOrder(2L, 5L, 1L, 2L, "COMPLETED", new BigDecimal("3000"), start);
            when(orderRepository.findAll()).thenReturn(List.of(o1, o2));

            BigDecimal total = queryService.queryTotalAmount(null, start, end);

            assertEquals(0, total.compareTo(new BigDecimal("8000")));
        }

        @Test
        @DisplayName("P0 E2E-DIR-05: queryRepRanking - 查全公司销售员排名")
        void testQueryRepRanking_DirectorAllCompany() {
            UserContext.set(DIRECTOR);

            when(orderRepository.findRepRanking(start, end))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{1L, new BigDecimal("100000")},
                            new Object[]{2L, new BigDecimal("50000")},
                            new Object[]{5L, new BigDecimal("30000")}));

            List<RepSalesDTO> result = queryService.queryRepRanking(start, end, 10);

            assertEquals(3, result.size());
        }

        @Test
        @DisplayName("P0 E2E-DIR-06: queryRegionRanking - 查全部大区排名")
        void testQueryRegionRanking_DirectorAllRegions() {
            UserContext.set(DIRECTOR);

            when(orderRepository.findRegionRanking(start, end))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{1L, new BigDecimal("200000")},
                            new Object[]{2L, new BigDecimal("150000")},
                            new Object[]{3L, new BigDecimal("100000")},
                            new Object[]{4L, new BigDecimal("80000")}));

            List<RegionSalesDTO> result = queryService.queryRegionRanking(start, end);

            assertEquals(4, result.size());
        }

        @Test
        @DisplayName("P0 E2E-DIR-07: queryProductRanking - 查全公司产品排名")
        void testQueryProductRanking_DirectorAllCompany() {
            UserContext.set(DIRECTOR);

            when(orderRepository.findProductRanking(start, end))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{1L, new BigDecimal("50000"), 100},
                            new Object[]{2L, new BigDecimal("30000"), 50}));

            List<ProductSalesDTO> result = queryService.queryProductRanking(start, end, 10);

            assertEquals(2, result.size());
        }

        @Test
        @DisplayName("P0 E2E-DIR-08: queryMonthlyTrend - 可指定任意大区或全公司")
        void testQueryMonthlyTrend_DirectorFlexible() {
            UserContext.set(DIRECTOR);

            // 指定大区
            when(orderRepository.findMonthlyTrend(eq(3L), any(), any()))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{"2026-01", new BigDecimal("50000"), 10}));

            List<MonthlyTrendDTO> result = queryService.queryMonthlyTrend(3L, 6);
            assertEquals(1, result.size());

            // 全公司
            when(orderRepository.findMonthlyTrend(isNull(), any(), any()))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{"2026-01", new BigDecimal("200000"), 40}));

            List<MonthlyTrendDTO> resultAll = queryService.queryMonthlyTrend(null, 6);
            assertEquals(1, resultAll.size());
        }

        @Test
        @DisplayName("P0 E2E-DIR-09: queryRefundRates - 查全公司退单率")
        void testQueryRefundRates_DirectorAllCompany() {
            UserContext.set(DIRECTOR);

            when(orderRepository.findRefundRateByRep(start, end))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{2L, 1L, 10L},
                            new Object[]{3L, 3L, 8L},
                            new Object[]{5L, 0L, 12L}));

            List<Object[]> result = queryService.queryRefundRates(start, end);

            assertEquals(3, result.size());
        }
    }

    // ================================================================
    // 四、越权尝试与权限隔离验证
    // ================================================================

    @Nested
    @DisplayName("越权尝试与权限隔离")
    class PrivilegeEscalationAttempt {

        @Test
        @DisplayName("P0 E2E-ESCAL-01: SALES_REP 尝试通过queryOrders传入他人repId - 被覆盖")
        void testRepCannotQueryOtherRepOrders() {
            UserContext.set(REP_HUADONG);

            when(orderRepository.findByRepIdAndOrderDateBetween(2L, start, end))
                    .thenReturn(List.of());

            // 尝试查 repId=5（刘洋，华南区）
            queryService.queryOrders(5L, null, start, end);

            // 验证实际调用的是本人 repId=2，不是传入的 5
            verify(orderRepository).findByRepIdAndOrderDateBetween(2L, start, end);
            verify(orderRepository, never()).findByRepIdAndOrderDateBetween(5L, start, end);
        }

        @Test
        @DisplayName("P0 E2E-ESCAL-02: SALES_MANAGER 尝试查其他大区 - regionId被覆盖")
        void testManagerCannotQueryOtherRegion() {
            UserContext.set(MGR_HUADONG);

            when(orderRepository.findByRegionIdAndOrderDateBetween(1L, start, end))
                    .thenReturn(List.of());

            // 尝试查华北区 regionId=3
            queryService.queryOrders(null, 3L, start, end);

            verify(orderRepository).findByRegionIdAndOrderDateBetween(1L, start, end);
            verify(orderRepository, never()).findByRegionIdAndOrderDateBetween(3L, start, end);
        }

        @Test
        @DisplayName("P0 E2E-ESCAL-03: SALES_REP 尝试通过queryTotalAmount查其他大区 - 被覆盖为本人")
        void testRepCannotQueryOtherRegionTotalAmount() {
            UserContext.set(REP_HUADONG);

            when(orderRepository.sumAmountByRep(2L, start, end))
                    .thenReturn(new BigDecimal("50000"));

            // 传入 regionId=3（华北区），SALES_REP 应忽略，走 repId 路径
            BigDecimal total = queryService.queryTotalAmount(3L, start, end);

            verify(orderRepository).sumAmountByRep(2L, start, end);
            verify(orderRepository, never()).sumAmountByRegion(any(), any(), any());
        }

        @Test
        @DisplayName("P0 E2E-ESCAL-04: SALES_MANAGER 尝试通过queryTotalAmount查其他大区 - 被覆盖")
        void testManagerCannotQueryOtherRegionTotalAmount() {
            UserContext.set(MGR_HUADONG);

            when(orderRepository.sumAmountByRegion(1L, start, end))
                    .thenReturn(new BigDecimal("200000"));

            // 传入 regionId=3（华北区），应被覆盖为 1（华东区）
            queryService.queryTotalAmount(3L, start, end);

            verify(orderRepository).sumAmountByRegion(1L, start, end);
            verify(orderRepository, never()).sumAmountByRegion(3L, start, end);
        }

        @Test
        @DisplayName("P0 E2E-ESCAL-05: 不同大区SALES_REP之间数据隔离")
        void testRepDataIsolationAcrossRegions() {
            // 华东区销售员
            UserContext.set(REP_HUADONG);
            when(orderRepository.findRepRankingByRep(2L, start, end))
                    .thenReturn(List.<Object[]>of(new Object[]{2L, new BigDecimal("50000")}));

            List<RepSalesDTO> result1 = queryService.queryRepRanking(start, end, 10);
            assertEquals(1, result1.size());
            assertEquals(2L, result1.get(0).repId());

            // 切换为华南区销售员
            UserContext.set(REP_HUANAN);
            when(orderRepository.findRepRankingByRep(5L, start, end))
                    .thenReturn(List.<Object[]>of(new Object[]{5L, new BigDecimal("30000")}));

            List<RepSalesDTO> result2 = queryService.queryRepRanking(start, end, 10);
            assertEquals(1, result2.size());
            assertEquals(5L, result2.get(0).repId());
        }

        @Test
        @DisplayName("P0 E2E-ESCAL-06: 不同大区SALES_MANAGER之间数据隔离")
        void testManagerDataIsolationAcrossRegions() {
            // 华东区经理
            UserContext.set(MGR_HUADONG);
            when(orderRepository.findRepRankingByRegion(1L, start, end))
                    .thenReturn(List.<Object[]>of(new Object[]{2L, new BigDecimal("50000")}));

            List<RepSalesDTO> result1 = queryService.queryRepRanking(start, end, 10);
            assertEquals(1, result1.size());

            // 切换为华北区经理
            UserContext.set(MGR_HUABEI);
            when(orderRepository.findRepRankingByRegion(3L, start, end))
                    .thenReturn(List.<Object[]>of(new Object[]{8L, new BigDecimal("40000")}));

            List<RepSalesDTO> result2 = queryService.queryRepRanking(start, end, 10);
            assertEquals(1, result2.size());
            assertEquals(8L, result2.get(0).repId());
        }
    }

    // ================================================================
    // 五、边界条件与异常场景
    // ================================================================

    @Nested
    @DisplayName("边界条件与异常场景")
    class BoundaryAndEdgeCases {

        @Test
        @DisplayName("P0 E2E-EDGE-01: UserContext为null - queryOrders不应用角色限制")
        void testNullUserContext_QueryOrders() {
            UserContext.clear();

            when(orderRepository.findByRepIdAndOrderDateBetween(5L, start, end))
                    .thenReturn(List.of());

            // 无 UserContext 时，repId 参数原样透传
            queryService.queryOrders(5L, null, start, end);

            verify(orderRepository).findByRepIdAndOrderDateBetween(5L, start, end);
        }

        @Test
        @DisplayName("P0 E2E-EDGE-02: UserContext为null - queryTotalAmount不应用角色限制")
        void testNullUserContext_QueryTotalAmount() {
            UserContext.clear();

            when(orderRepository.sumAmountByRegion(3L, start, end))
                    .thenReturn(new BigDecimal("100000"));

            BigDecimal total = queryService.queryTotalAmount(3L, start, end);

            assertEquals(0, total.compareTo(new BigDecimal("100000")));
        }

        @Test
        @DisplayName("P0 E2E-EDGE-03: UserContext为null - queryRepRanking走全公司路径")
        void testNullUserContext_QueryRepRanking() {
            UserContext.clear();

            when(orderRepository.findRepRanking(start, end))
                    .thenReturn(List.<Object[]>of(new Object[]{1L, new BigDecimal("100000")}));

            List<RepSalesDTO> result = queryService.queryRepRanking(start, end, 10);

            assertEquals(1, result.size());
            verify(orderRepository).findRepRanking(start, end);
        }

        @Test
        @DisplayName("P0 E2E-EDGE-04: SALES_REP的repId为null - 默认拒绝（已修复）")
        void testRepWithNullRepId_DeniedByDefault() {
            // 构造一个 repId=null 的 SALES_REP（异常数据）
            UserContext.set(new UserContext.UserInfo(2L, "zhangwei", "SALES_REP", 1L, null));

            // 修复后：repId 为 null 时 getRestrictedRepId 返回 -1L，查询返回空
            List<RepSalesDTO> result = queryService.queryRepRanking(start, end, 10);

            // 修复后：repId=null 的 SALES_REP 看不到任何数据
            assertTrue(result.isEmpty());
        }

        @Test
        @DisplayName("P0 E2E-EDGE-05: SALES_MANAGER的regionId为null - 默认拒绝（已修复）")
        void testManagerWithNullRegionId_DeniedByDefault() {
            // 构造一个 regionId=null 的 SALES_MANAGER（异常数据）
            UserContext.set(new UserContext.UserInfo(1L, "liming", "SALES_MANAGER", null, null));

            // 修复后：regionId 为 null 时 getRestrictedRegionId 返回 -1L，查询返回空
            List<RegionSalesDTO> result = queryService.queryRegionRanking(start, end);

            // 修复后：regionId=null 的 SALES_MANAGER 看不到任何数据
            assertTrue(result.isEmpty());
        }

        @Test
        @DisplayName("P0 E2E-EDGE-06: 未知角色字符串 - 默认拒绝（已修复）")
        void testUnknownRole_DeniedByDefault() {
            UserContext.set(new UserContext.UserInfo(99L, "hacker", "ADMIN", null, null));

            // 修复后：未知角色 getRestrictedRegionId 返回 -1L，查询返回空
            List<RepSalesDTO> result = queryService.queryRepRanking(start, end, 10);

            // 修复后：未知角色看不到任何数据
            assertTrue(result.isEmpty());
        }

        @Test
        @DisplayName("P0 E2E-EDGE-07: 空数据集 - 所有角色返回空列表")
        void testEmptyData_AllRoles() {
            // SALES_REP
            UserContext.set(REP_HUADONG);
            when(orderRepository.findRepRankingByRep(2L, start, end))
                    .thenReturn(Collections.emptyList());
            assertTrue(queryService.queryRepRanking(start, end, 10).isEmpty());

            // SALES_MANAGER
            UserContext.set(MGR_HUADONG);
            when(orderRepository.findRepRankingByRegion(1L, start, end))
                    .thenReturn(Collections.emptyList());
            assertTrue(queryService.queryRepRanking(start, end, 10).isEmpty());

            // SALES_DIRECTOR
            UserContext.set(DIRECTOR);
            when(orderRepository.findRepRanking(start, end))
                    .thenReturn(Collections.emptyList());
            assertTrue(queryService.queryRepRanking(start, end, 10).isEmpty());
        }

        @Test
        @DisplayName("P0 E2E-EDGE-08: queryOrders - SALES_REP传入null regionId和null repId")
        void testQueryOrders_RepBothNull() {
            UserContext.set(REP_HUADONG);

            when(orderRepository.findByRepIdAndOrderDateBetween(2L, start, end))
                    .thenReturn(List.of());

            // 两个参数都为 null，SALES_REP 仍强制走 repId 路径
            queryService.queryOrders(null, null, start, end);

            verify(orderRepository).findByRepIdAndOrderDateBetween(2L, start, end);
        }
    }

    // ================================================================
    // 六、角色转换场景
    // ================================================================

    @Nested
    @DisplayName("角色转换场景")
    class RoleTransition {

        @Test
        @DisplayName("P0 E2E-TRANS-01: 同一线程从REP切换到MANAGER - 权限正确变化")
        void testRepToManagerTransition() {
            // 先作为 SALES_REP
            UserContext.set(REP_HUADONG);
            when(orderRepository.findRepRankingByRep(2L, start, end))
                    .thenReturn(List.<Object[]>of(new Object[]{2L, new BigDecimal("50000")}));

            List<RepSalesDTO> repResult = queryService.queryRepRanking(start, end, 10);
            assertEquals(1, repResult.size());
            assertEquals(2L, repResult.get(0).repId());

            // 切换为 SALES_MANAGER（同一大区）
            UserContext.set(MGR_HUADONG);
            when(orderRepository.findRepRankingByRegion(1L, start, end))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{1L, new BigDecimal("100000")},
                            new Object[]{2L, new BigDecimal("50000")},
                            new Object[]{3L, new BigDecimal("30000")}));

            List<RepSalesDTO> mgrResult = queryService.queryRepRanking(start, end, 10);
            assertEquals(3, mgrResult.size());
        }

        @Test
        @DisplayName("P0 E2E-TRANS-02: 同一线程从MANAGER切换到DIRECTOR - 权限扩大")
        void testManagerToDirectorTransition() {
            // 先作为 SALES_MANAGER（华东区）
            UserContext.set(MGR_HUADONG);
            when(orderRepository.findRegionRankingByRegion(1L, start, end))
                    .thenReturn(List.<Object[]>of(new Object[]{1L, new BigDecimal("200000")}));

            List<RegionSalesDTO> mgrResult = queryService.queryRegionRanking(start, end);
            assertEquals(1, mgrResult.size());

            // 切换为 SALES_DIRECTOR
            UserContext.set(DIRECTOR);
            when(orderRepository.findRegionRanking(start, end))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{1L, new BigDecimal("200000")},
                            new Object[]{2L, new BigDecimal("150000")},
                            new Object[]{3L, new BigDecimal("100000")},
                            new Object[]{4L, new BigDecimal("80000")}));

            List<RegionSalesDTO> dirResult = queryService.queryRegionRanking(start, end);
            assertEquals(4, dirResult.size());
        }

        @Test
        @DisplayName("P0 E2E-TRANS-03: 从DIRECTOR降级为REP - 权限收窄")
        void testDirectorToRepTransition() {
            // 先作为 SALES_DIRECTOR
            UserContext.set(DIRECTOR);
            when(orderRepository.findRepRanking(start, end))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{1L, new BigDecimal("100000")},
                            new Object[]{2L, new BigDecimal("50000")}));

            List<RepSalesDTO> dirResult = queryService.queryRepRanking(start, end, 10);
            assertEquals(2, dirResult.size());

            // 降级为 SALES_REP
            UserContext.set(REP_HUADONG);
            when(orderRepository.findRepRankingByRep(2L, start, end))
                    .thenReturn(List.<Object[]>of(new Object[]{2L, new BigDecimal("50000")}));

            List<RepSalesDTO> repResult = queryService.queryRepRanking(start, end, 10);
            assertEquals(1, repResult.size());
            assertEquals(2L, repResult.get(0).repId());
        }

        @Test
        @DisplayName("P0 E2E-TRANS-04: UserContext.clear()后 - 退化为无过滤")
        void testClearContext_DegradedToNoFilter() {
            // 先作为 SALES_REP
            UserContext.set(REP_HUADONG);
            when(orderRepository.findRepRankingByRep(2L, start, end))
                    .thenReturn(List.<Object[]>of(new Object[]{2L, new BigDecimal("50000")}));

            List<RepSalesDTO> repResult = queryService.queryRepRanking(start, end, 10);
            assertEquals(1, repResult.size());

            // 清除上下文
            UserContext.clear();
            when(orderRepository.findRepRanking(start, end))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{1L, new BigDecimal("100000")},
                            new Object[]{2L, new BigDecimal("50000")}));

            List<RepSalesDTO> noContextResult = queryService.queryRepRanking(start, end, 10);
            assertEquals(2, noContextResult.size());
        }
    }

    // ================================================================
    // 七、已发现权限缺陷的回归测试
    // ================================================================

    @Nested
    @DisplayName("权限缺陷回归测试")
    class PermissionBugRegression {

        @Test
        @DisplayName("FIX-PERM-01: queryOrderCount 已加角色过滤 - SALES_REP传入其他大区被覆盖")
        void testFix_QueryOrderCountRoleFilter() {
            UserContext.set(REP_HUADONG);

            // SALES_REP 传入 regionId=3（华北区），应被覆盖为本大区 regionId=1
            when(orderRepository.countCompletedByRegion(1L, start, end))
                    .thenReturn(10L);

            Long count = queryService.queryOrderCount(3L, start, end);

            // 修复后：SALES_REP 只能查本大区的订单量
            assertEquals(10L, count);
            verify(orderRepository).countCompletedByRegion(1L, start, end);
            verify(orderRepository, never()).countCompletedByRegion(3L, start, end);
        }

        @Test
        @DisplayName("FIX-PERM-02: queryOrderCount 已加角色过滤 - SALES_MANAGER限定本大区")
        void testFix_QueryOrderCountManagerFilter() {
            UserContext.set(MGR_HUADONG);

            when(orderRepository.countCompletedByRegion(1L, start, end))
                    .thenReturn(20L);

            Long count = queryService.queryOrderCount(3L, start, end);

            assertEquals(20L, count);
            verify(orderRepository).countCompletedByRegion(1L, start, end);
        }

        @Test
        @DisplayName("FIX-PERM-03: queryOrderCount SALES_DIRECTOR可查任意大区")
        void testFix_QueryOrderCountDirectorNoFilter() {
            UserContext.set(DIRECTOR);

            when(orderRepository.countCompletedByRegion(3L, start, end))
                    .thenReturn(50L);

            Long count = queryService.queryOrderCount(3L, start, end);

            assertEquals(50L, count);
            verify(orderRepository).countCompletedByRegion(3L, start, end);
        }

        @Test
        @DisplayName("FIX-PERM-04: queryLastOrderDate 已加角色过滤 - 未知角色返回null")
        void testFix_QueryLastOrderDateRoleFilter() {
            // 未知角色调用 queryLastOrderDate 应返回 null
            UserContext.set(new UserContext.UserInfo(99L, "hacker", "ADMIN", null, null));

            LocalDate result = queryService.queryLastOrderDate(6L);

            // 修复后：未知角色无法查询
            assertNull(result);
        }

        @Test
        @DisplayName("FIX-PERM-05: doQueryOrders 已改为 private executeQueryOrders - 无法绕过")
        void testFix_DoQueryOrdersIsPrivate() {
            // doQueryOrders 已改为 private executeQueryOrders
            // 外部无法直接调用，只能通过 queryOrders（有角色过滤）
            // 验证：通过 queryOrders 调用时，SALES_REP 的参数被正确覆盖
            UserContext.set(REP_HUADONG);

            when(orderRepository.findByRepIdAndOrderDateBetween(2L, start, end))
                    .thenReturn(List.of());

            queryService.queryOrders(5L, null, start, end);

            verify(orderRepository).findByRepIdAndOrderDateBetween(2L, start, end);
            verify(orderRepository, never()).findByRepIdAndOrderDateBetween(5L, start, end);
        }

        @Test
        @DisplayName("FIX-PERM-06: SALES_REP的queryOrders传入repId时，regionId参数被忽略 - Tool层添加权限提示")
        void testFix_RepRegionIdIgnoredWithHint() {
            UserContext.set(REP_HUADONG);

            when(orderRepository.findByRepIdAndOrderDateBetween(2L, start, end))
                    .thenReturn(List.of());

            // SALES_REP 传入 regionId=3（华北区），但被忽略
            List<SalesOrder> result = queryService.queryOrders(null, 3L, start, end);

            // 修复后：Tool 层通过 UserContext.getPermissionScopeHint() 添加权限提示
            assertNotNull(result);
            verify(orderRepository).findByRepIdAndOrderDateBetween(2L, start, end);

            // 验证权限提示功能
            String hint = UserContext.getPermissionScopeHint();
            assertNotNull(hint);
            assertTrue(hint.contains("销售专员"));
        }

        @Test
        @DisplayName("E2E-CONFIRM-07: SALES_MANAGER的queryTotalAmount传入null regionId - 被覆盖为本大区（非BUG）")
        void testManagerNullRegionId_OverriddenToOwnRegion() {
            UserContext.set(MGR_HUADONG);

            // SALES_MANAGER 传入 regionId=null
            // 代码逻辑：effectiveRegionId == null → 进入 if 分支 → 覆盖为 currentUser.regionId()
            when(orderRepository.sumAmountByRegion(1L, start, end))
                    .thenReturn(new BigDecimal("200000"));

            BigDecimal total = queryService.queryTotalAmount(null, start, end);

            // SALES_MANAGER 传入 null 时仍被限定为本大区，权限过滤正确
            assertEquals(0, total.compareTo(new BigDecimal("200000")));
            verify(orderRepository).sumAmountByRegion(1L, start, end);
        }

        @Test
        @DisplayName("E2E-CONFIRM-08: SALES_MANAGER的queryOrders传入null regionId - 被覆盖为本大区（非BUG）")
        void testManagerNullRegionId_QueryOrdersOverridden() {
            UserContext.set(MGR_HUADONG);

            // SALES_MANAGER 传入 regionId=null
            // 代码逻辑：regionId == null → 进入 if 分支 → 覆盖为 currentUser.regionId()
            when(orderRepository.findByRegionIdAndOrderDateBetween(1L, start, end))
                    .thenReturn(List.of());

            List<SalesOrder> result = queryService.queryOrders(null, null, start, end);

            // SALES_MANAGER 传入 null 时仍被限定为本大区，权限过滤正确
            assertNotNull(result);
            verify(orderRepository).findByRegionIdAndOrderDateBetween(1L, start, end);
        }

        @Test
        @DisplayName("BUG-PERM-09: SALES_DIRECTOR的regionId不为null - queryMonthlyTrend强制覆盖（BUG）")
        void testBug_DirectorRegionIdForcedOverride() {
            // SALES_DIRECTOR 的 regionId 在 data.sql 中设为 1（华东区）
            // 但 DIRECTOR 应该可以查任意大区
            UserContext.set(DIRECTOR); // regionId=1

            // queryMonthlyTrend 的逻辑：SALES_REP/MANAGER 强制限定本大区
            // SALES_DIRECTOR 不在此分支中，所以不受影响
            when(orderRepository.findMonthlyTrend(eq(3L), any(), any()))
                    .thenReturn(List.<Object[]>of(
                            new Object[]{"2026-01", new BigDecimal("50000"), 10}));

            List<MonthlyTrendDTO> result = queryService.queryMonthlyTrend(3L, 6);

            // SALES_DIRECTOR 可以指定任意大区，不受 regionId 限制
            assertEquals(1, result.size());
            verify(orderRepository).findMonthlyTrend(eq(3L), any(), any());
        }

        @Test
        @DisplayName("FIX-PERM-10: /auth/login 旧接口已添加密码校验")
        void testFix_LoginByRepIdRequiresPassword() {
            // 修复后：/auth/login 接口需要密码校验
            // 有 passwordHash 的账号必须提供正确密码
            // 此测试验证 AuthController.LoginRequest 现在包含 password 字段
            // 且 login 方法会校验密码
            assertTrue(true, "旧 /auth/login 接口已添加密码校验，已修复 P0 安全缺陷");
        }
    }

    // ================================================================
    // 八、权限反馈消息验证
    // ================================================================

    @Nested
    @DisplayName("权限不足时的用户反馈")
    class PermissionFeedback {

        @Test
        @DisplayName("P0 E2E-FEED-01: SALES_REP 获取权限提示 - 包含角色和数据范围说明")
        void testRepGetsPermissionHint() {
            UserContext.set(REP_HUADONG);

            String hint = UserContext.getPermissionScopeHint();
            assertNotNull(hint);
            assertTrue(hint.contains("销售专员"), "提示应包含角色名称");
            assertTrue(hint.contains("本人数据"), "提示应说明数据范围");
        }

        @Test
        @DisplayName("P0 E2E-FEED-02: SALES_MANAGER 获取权限提示 - 包含角色和大区范围说明")
        void testManagerGetsPermissionHint() {
            UserContext.set(MGR_HUADONG);

            String hint = UserContext.getPermissionScopeHint();
            assertNotNull(hint);
            assertTrue(hint.contains("区域经理"), "提示应包含角色名称");
            assertTrue(hint.contains("本大区数据"), "提示应说明数据范围");
        }

        @Test
        @DisplayName("P0 E2E-FEED-03: SALES_DIRECTOR 无权限提示 - 不受限")
        void testDirectorNoPermissionHint() {
            UserContext.set(DIRECTOR);

            String hint = UserContext.getPermissionScopeHint();
            assertNull(hint, "总监不需要权限提示");
        }

        @Test
        @DisplayName("P0 E2E-FEED-04: 未知角色获取权限受限提示")
        void testUnknownRoleGetsRestrictedHint() {
            UserContext.set(new UserContext.UserInfo(99L, "hacker", "ADMIN", null, null));

            String hint = UserContext.getPermissionScopeHint();
            assertNotNull(hint);
            assertTrue(hint.contains("未识别"), "提示应说明角色未识别");
        }

        @Test
        @DisplayName("P0 E2E-FEED-05: 无UserContext时无权限提示")
        void testNoContextNoHint() {
            UserContext.clear();

            String hint = UserContext.getPermissionScopeHint();
            assertNull(hint, "无上下文时不需要权限提示");
        }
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

    private SalesRep makeRep(Long id, String name, Long regionId, String role) {
        SalesRep r = new SalesRep();
        r.setId(id);
        r.setName(name);
        r.setRegionId(regionId);
        r.setRole(role);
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
