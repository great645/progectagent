package com.jiangwei.salesAgent.service;

import com.jiangwei.salesAgent.dto.MonthlyTrendDTO;
import com.jiangwei.salesAgent.dto.ProductSalesDTO;
import com.jiangwei.salesAgent.dto.RegionSalesDTO;
import com.jiangwei.salesAgent.dto.RepSalesDTO;
import com.jiangwei.salesAgent.entity.Product;
import com.jiangwei.salesAgent.entity.SalesOrder;
import com.jiangwei.salesAgent.entity.SalesRep;
import com.jiangwei.salesAgent.repository.ProductRepository;
import com.jiangwei.salesAgent.repository.SalesOrderRepository;
import com.jiangwei.salesAgent.repository.SalesRegionRepository;
import com.jiangwei.salesAgent.repository.SalesRepRepository;
import com.jiangwei.salesAgent.security.UserContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@Slf4j
public class SalesQueryService {

    private static final Set<String> VALID_ROLES = Set.of("SALES_REP", "SALES_MANAGER", "SALES_DIRECTOR");

    /** 新事实层：财务发票 + ToB 订单。 */
    public static final String DS_NEW = "FIN_INVOICE+TOB_ORDER";
    /** 旧 3C 订单兼容口径（仅在指定周期/范围无新事实数据时降级使用）。 */
    public static final String DS_LEGACY = "LEGACY_3C_ORDER";
    private static final ThreadLocal<String> LAST_DATA_SOURCE = new ThreadLocal<>();

    private final SalesOrderRepository orderRepository;
    private final SalesRepRepository repRepository;
    private final ProductRepository productRepository;
    private final SalesRegionRepository regionRepository;
    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public SalesQueryService(SalesOrderRepository orderRepository,
                             SalesRepRepository repRepository,
                             ProductRepository productRepository,
                             SalesRegionRepository regionRepository,
                             JdbcTemplate jdbcTemplate) {
        this.orderRepository = orderRepository;
        this.repRepository = repRepository;
        this.productRepository = productRepository;
        this.regionRepository = regionRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 兼容既有单元测试/旧调用：不提供 JdbcTemplate 时只走旧口径。 */
    public SalesQueryService(SalesOrderRepository orderRepository,
                             SalesRepRepository repRepository,
                             ProductRepository productRepository,
                             SalesRegionRepository regionRepository) {
        this(orderRepository, repRepository, productRepository, regionRepository, null);
    }

    public String lastDataSource() {
        String v = LAST_DATA_SOURCE.get();
        return v == null ? DS_LEGACY : v;
    }

    public boolean lastLegacy() {
        return DS_LEGACY.equals(lastDataSource());
    }

    /** 供销售问答工具在结果尾部明确标注口径与兼容降级。 */
    public String dataSourceHint() {
        if (lastLegacy()) {
            return "\n口径：dataSource=" + DS_LEGACY
                    + "（该周期/范围无新财务发票+ToB 事实，已降级旧 sales_order 口径，仅供参考）";
        }
        return "\n口径：dataSource=" + DS_NEW + "（财务发票 fin_invoice + ToB 销售订单；已排除旧 3C 订单）";
    }

    // ============================================================
    // 权限过滤辅助方法
    // ============================================================

    /**
     * 判断当前用户是否为 SALES_DIRECTOR。
     * 仅 SALES_DIRECTOR 可访问全公司数据。
     */
    private boolean isDirector() {
        UserContext.UserInfo u = UserContext.get();
        return u != null && "SALES_DIRECTOR".equals(u.role());
    }

    /**
     * 获取当前用户限定的大区ID。
     * SALES_DIRECTOR 返回 null（不限定）；
     * SALES_MANAGER 返回本大区ID；
     * SALES_REP 返回 -1（专员必须走 repId 级过滤，不能查大区汇总）；
     * 无上下文、未知角色或关键字段缺失时返回 -1L（拒绝访问）。
     */
    private Long getRestrictedRegionId() {
        UserContext.UserInfo u = UserContext.get();
        if (u == null || u.role() == null) {
            log.warn("无用户上下文访问销售数据，默认拒绝");
            return -1L;
        }
        String role = u.role();
        if (!VALID_ROLES.contains(role)) {
            log.warn("未知角色 [{}] 尝试访问数据，默认拒绝", role);
            return -1L;
        }
        if ("SALES_DIRECTOR".equals(role)) return null; // 总监不限制
        if ("SALES_MANAGER".equals(role)) {
            if (u.regionId() == null) {
                log.warn("角色 [{}] 的 regionId 为 null，默认拒绝", role);
                return -1L;
            }
            return u.regionId();
        }
        // SALES_REP：区域级汇总同样属于他人数据，禁止
        return -1L;
    }

    /**
     * 获取当前用户限定的销售员ID。
     * SALES_REP 返回本人 repId；
     * SALES_MANAGER / SALES_DIRECTOR 返回 null（不限定到个人）；
     * 无上下文、未知角色或关键字段缺失时返回 -1L（拒绝访问）。
     */
    private Long getRestrictedRepId() {
        UserContext.UserInfo u = UserContext.get();
        if (u == null || u.role() == null) {
            log.warn("无用户上下文访问销售数据，默认拒绝");
            return -1L;
        }
        if (!VALID_ROLES.contains(u.role())) {
            log.warn("未知角色 [{}] 尝试访问数据，默认拒绝", u.role());
            return -1L;
        }
        if (!"SALES_REP".equals(u.role())) return null;
        if (u.repId() == null) {
            log.warn("SALES_REP 的 repId 为 null，默认拒绝");
            return -1L;
        }
        return u.repId();
    }

    // ============================================================
    // 基础查询（已有角色过滤）
    // ============================================================

    public List<SalesOrder> queryOrders(Long repId, Long regionId,
                                        LocalDate start, LocalDate end) {
        Long restrictedRepId = getRestrictedRepId();
        if (restrictedRepId != null) {
            if (restrictedRepId < 0) return Collections.emptyList(); // 拒绝
            repId = restrictedRepId;
            regionId = null; // SALES_REP 忽略 regionId
        } else {
            Long restrictedRegionId = getRestrictedRegionId();
            if (restrictedRegionId != null) {
                if (restrictedRegionId < 0) return Collections.emptyList(); // 拒绝
                // SALES_MANAGER 传入的 repId 必须属于本大区，否则拒绝
                if (repId != null) {
                    boolean sameRegion = repRepository.findById(repId)
                            .map(rep -> restrictedRegionId.equals(rep.getRegionId()))
                            .orElse(false);
                    if (!sameRegion) {
                        log.warn("SALES_MANAGER 尝试查询非本大区销售员 repId={}", repId);
                        return Collections.emptyList();
                    }
                    return executeQueryOrders(repId, null, start, end);
                }
                regionId = restrictedRegionId;
            }
        }
        return executeQueryOrders(repId, regionId, start, end);
    }

    private List<SalesOrder> executeQueryOrders(Long repId, Long regionId,
                                          LocalDate start, LocalDate end) {
        if (newFactsAvailable(start, end, repId, regionId)) {
            LAST_DATA_SOURCE.set(DS_NEW);
            return queryNewOrders(start, end, repId, regionId);
        }
        LAST_DATA_SOURCE.set(DS_LEGACY);
        if (repId != null) {
            return orderRepository.findByRepIdAndOrderDateBetween(repId, start, end);
        }
        if (regionId != null) {
            return orderRepository.findByRegionIdAndOrderDateBetween(regionId, start, end);
        }
        return orderRepository.findAll().stream()
                .filter(o -> !o.getOrderDate().isBefore(start) && !o.getOrderDate().isAfter(end))
                .collect(Collectors.toList());
    }

    /**
     * 总销售额——已加角色过滤：
     *   - SALES_REP   仅查本人
     *   - SALES_MANAGER 限定本大区
     *   - SALES_DIRECTOR  按入参
     */
    public BigDecimal queryTotalAmount(Long regionId, LocalDate start, LocalDate end) {
        Long restrictedRepId = getRestrictedRepId();
        if (restrictedRepId != null) {
            if (restrictedRepId < 0) return BigDecimal.ZERO; // 拒绝
            if (newFactsAvailable(start, end, restrictedRepId, null)) {
                LAST_DATA_SOURCE.set(DS_NEW);
                return newTotalAmount(start, end, restrictedRepId, null);
            }
            LAST_DATA_SOURCE.set(DS_LEGACY);
            return orderRepository.sumAmountByRep(restrictedRepId, start, end);
        }

        Long restrictedRegionId = getRestrictedRegionId();
        if (restrictedRegionId != null) {
            if (restrictedRegionId < 0) return BigDecimal.ZERO; // 拒绝
            regionId = restrictedRegionId;
        }

        if (newFactsAvailable(start, end, null, regionId)) {
            LAST_DATA_SOURCE.set(DS_NEW);
            return newTotalAmount(start, end, null, regionId);
        }
        LAST_DATA_SOURCE.set(DS_LEGACY);
        if (regionId != null) {
            return orderRepository.sumAmountByRegion(regionId, start, end);
        }
        return orderRepository.findAll().stream()
                .filter(o -> "COMPLETED".equals(o.getStatus()))
                .filter(o -> !o.getOrderDate().isBefore(start) && !o.getOrderDate().isAfter(end))
                .map(SalesOrder::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    // ============================================================
    // 排名查询（加角色过滤 + 缓存 key 加 userId）
    // ============================================================

    /**
     * 销售员排名。
     *   - SALES_REP   仅返回本人（单条）
     *   - SALES_MANAGER 限定本大区
     *   - SALES_DIRECTOR  全部
     */
    @Cacheable(value = "rep-ranking",
            key = "#root.target.userCacheKey() + '_' + #start.toString() + '_' + #end.toString() + '_' + #topN")
    public List<RepSalesDTO> queryRepRanking(LocalDate start, LocalDate end, int topN) {
        log.debug("查询销售员排名（未命中缓存）: start={}, end={}", start, end);

        Long restrictedRepId = getRestrictedRepId();
        List<Object[]> raw;
        if (restrictedRepId != null) {
            if (restrictedRepId < 0) return Collections.emptyList(); // 拒绝
            if (newFactsAvailable(start, end, restrictedRepId, null)) {
                LAST_DATA_SOURCE.set(DS_NEW);
                raw = newRepRanking(start, end, restrictedRepId, null);
            } else {
                LAST_DATA_SOURCE.set(DS_LEGACY);
                raw = orderRepository.findRepRankingByRep(restrictedRepId, start, end);
            }
        } else {
            Long restrictedRegionId = getRestrictedRegionId();
            if (restrictedRegionId != null) {
                if (restrictedRegionId < 0) return Collections.emptyList(); // 拒绝
                if (newFactsAvailable(start, end, null, restrictedRegionId)) {
                    LAST_DATA_SOURCE.set(DS_NEW);
                    raw = newRepRanking(start, end, null, restrictedRegionId);
                } else {
                    LAST_DATA_SOURCE.set(DS_LEGACY);
                    raw = orderRepository.findRepRankingByRegion(restrictedRegionId, start, end);
                }
            } else {
                if (newFactsAvailable(start, end, null, null)) {
                    LAST_DATA_SOURCE.set(DS_NEW);
                    raw = newRepRanking(start, end, null, null);
                } else {
                    LAST_DATA_SOURCE.set(DS_LEGACY);
                    raw = orderRepository.findRepRanking(start, end);
                }
            }
        }

        Map<Long, SalesRep> repMap = repRepository.findAll().stream()
                .collect(Collectors.toMap(SalesRep::getId, r -> r));
        Map<Long, String> regionNameMap = regionRepository.findAll().stream()
                .collect(Collectors.toMap(r -> r.getId(), r -> r.getName()));

        List<RepSalesDTO> result = new ArrayList<>();
        for (Object[] row : raw) {
            Long repId = ((Number) row[0]).longValue();
            BigDecimal total = new BigDecimal(row[1].toString());
            SalesRep rep = repMap.get(repId);
            if (rep == null) continue;

            String regionName = regionNameMap.getOrDefault(rep.getRegionId(), "未知");
            result.add(new RepSalesDTO(repId, rep.getName(), rep.getRegionId(),
                    regionName, total, 0));

            if (result.size() >= topN) break;
        }
        return result;
    }

    /**
     * 大区排名。
     *   - SALES_REP 无大区汇总权限，返回空
     *   - SALES_MANAGER 仅本人管辖大区（单条）
     *   - SALES_DIRECTOR 全部
     */
    @Cacheable(value = "region-ranking",
            key = "#root.target.userCacheKey() + '_' + #start.toString() + '_' + #end.toString()")
    public List<RegionSalesDTO> queryRegionRanking(LocalDate start, LocalDate end) {
        log.debug("查询大区排名（未命中缓存）");

        Long restrictedRegionId = getRestrictedRegionId();
        List<Object[]> raw;
        if (restrictedRegionId != null) {
            if (restrictedRegionId < 0) return Collections.emptyList(); // 拒绝
            if (newFactsAvailable(start, end, null, restrictedRegionId)) {
                LAST_DATA_SOURCE.set(DS_NEW);
                raw = newRegionRanking(start, end, restrictedRegionId);
            } else {
                LAST_DATA_SOURCE.set(DS_LEGACY);
                raw = orderRepository.findRegionRankingByRegion(restrictedRegionId, start, end);
            }
        } else {
            if (newFactsAvailable(start, end, null, null)) {
                LAST_DATA_SOURCE.set(DS_NEW);
                raw = newRegionRanking(start, end, null);
            } else {
                LAST_DATA_SOURCE.set(DS_LEGACY);
                raw = orderRepository.findRegionRanking(start, end);
            }
        }

        Map<Long, String> regionNameMap = regionRepository.findAll().stream()
                .collect(Collectors.toMap(r -> r.getId(), r -> r.getName()));

        return raw.stream().map(row -> {
            Long regionId = ((Number) row[0]).longValue();
            BigDecimal total = new BigDecimal(row[1].toString());
            String regionName = regionNameMap.getOrDefault(regionId, "未知");
            return new RegionSalesDTO(regionId, regionName, total, 0, BigDecimal.ZERO);
        }).collect(Collectors.toList());
    }

    /**
     * 产品排名。
     *   - SALES_REP   仅本人
     *   - SALES_MANAGER 限定本大区
     *   - SALES_DIRECTOR 全部
     */
    @Cacheable(value = "product-ranking",
            key = "#root.target.userCacheKey() + '_' + #start.toString() + '_' + #end.toString() + '_' + #topN")
    public List<ProductSalesDTO> queryProductRanking(LocalDate start, LocalDate end, int topN) {
        Long restrictedRepId = getRestrictedRepId();
        List<Object[]> raw;
        if (restrictedRepId != null) {
            if (restrictedRepId < 0) return Collections.emptyList(); // 无上下文/未知角色：拒绝
            if (newFactsAvailable(start, end, restrictedRepId, null)) {
                LAST_DATA_SOURCE.set(DS_NEW);
                raw = newProductRanking(start, end, restrictedRepId, null);
            } else {
                LAST_DATA_SOURCE.set(DS_LEGACY);
                raw = orderRepository.findProductRankingByRep(restrictedRepId, start, end);
            }
        } else {
            Long restrictedRegionId = getRestrictedRegionId();
            if (restrictedRegionId != null) {
                if (restrictedRegionId < 0) return Collections.emptyList(); // 拒绝
                if (newFactsAvailable(start, end, null, restrictedRegionId)) {
                    LAST_DATA_SOURCE.set(DS_NEW);
                    raw = newProductRanking(start, end, null, restrictedRegionId);
                } else {
                    LAST_DATA_SOURCE.set(DS_LEGACY);
                    raw = orderRepository.findProductRankingByRegion(restrictedRegionId, start, end);
                }
            } else {
                if (newFactsAvailable(start, end, null, null)) {
                    LAST_DATA_SOURCE.set(DS_NEW);
                    raw = newProductRanking(start, end, null, null);
                } else {
                    LAST_DATA_SOURCE.set(DS_LEGACY);
                    raw = orderRepository.findProductRanking(start, end);
                }
            }
        }

        Map<Long, Product> productMap = productRepository.findAll().stream()
                .collect(Collectors.toMap(p -> p.getId(), p -> p));

        List<ProductSalesDTO> result = new ArrayList<>();
        for (Object[] row : raw) {
            Long productId = ((Number) row[0]).longValue();
            BigDecimal total = new BigDecimal(row[1].toString());
            Integer qty = ((Number) row[2]).intValue();
            Product p = productMap.get(productId);
            if (p == null) continue;
            result.add(new ProductSalesDTO(productId, p.getSkuCode(), p.getName(),
                    p.getCategory(), total, qty));
            if (result.size() >= topN) break;
        }
        return result;
    }

    // ============================================================
    // 趋势分析
    // ============================================================

    /**
     * 月度趋势。
     *   - SALES_REP 仅本人
     *   - SALES_MANAGER 强制限定本大区
     *   - SALES_DIRECTOR 按入参
     */
    @Cacheable(value = "monthly-trend",
            key = "#root.target.userCacheKey() + '_' + (#regionId == null ? 'all' : #regionId.toString()) + '_' + #months")
    public List<MonthlyTrendDTO> queryMonthlyTrend(Long regionId, int months) {
        log.debug("查询月度趋势（未命中缓存）: regionId={}, months={}", regionId, months);

        LocalDate end = LocalDate.now();
        LocalDate start = end.minusMonths(months).withDayOfMonth(1);

        Long restrictedRepId = getRestrictedRepId();
        List<Object[]> raw;
        if (restrictedRepId != null) {
            if (restrictedRepId < 0) return Collections.emptyList(); // 无上下文/未知角色：拒绝
            if (newFactsAvailable(start, end, restrictedRepId, null)) {
                LAST_DATA_SOURCE.set(DS_NEW);
                raw = newMonthlyTrend(start, end, restrictedRepId, null);
            } else {
                LAST_DATA_SOURCE.set(DS_LEGACY);
                raw = orderRepository.findMonthlyTrendByRep(restrictedRepId, start, end);
            }
        } else {
            Long restrictedRegionId = getRestrictedRegionId();
            Long effectiveRegionId;
            if (restrictedRegionId != null) {
                if (restrictedRegionId < 0) return Collections.emptyList(); // 拒绝
                effectiveRegionId = restrictedRegionId; // SALES_MANAGER 强制本大区
            } else {
                effectiveRegionId = regionId; // SALES_DIRECTOR 按入参
            }
            if (newFactsAvailable(start, end, null, effectiveRegionId)) {
                LAST_DATA_SOURCE.set(DS_NEW);
                raw = newMonthlyTrend(start, end, null, effectiveRegionId);
            } else {
                LAST_DATA_SOURCE.set(DS_LEGACY);
                raw = orderRepository.findMonthlyTrend(effectiveRegionId, start, end);
            }
        }

        return raw.stream().map(row -> new MonthlyTrendDTO(
                row[0].toString(),
                new BigDecimal(row[1].toString()),
                ((Number) row[2]).intValue()
        )).collect(Collectors.toList());
    }

    public BigDecimal calcGrowthRate(BigDecimal current, BigDecimal previous) {
        if (previous == null || previous.compareTo(BigDecimal.ZERO) == 0) {
            return null;
        }
        return current.subtract(previous)
                .divide(previous, 4, RoundingMode.HALF_UP)
                .multiply(BigDecimal.valueOf(100))
                .setScale(2, RoundingMode.HALF_UP);
    }

    // ============================================================
    // 异常检测辅助（已加角色过滤）
    // ============================================================

    /**
     * 查询产品最后出单日期——按角色过滤：
     * SALES_REP 仅本人；SALES_MANAGER 本大区；SALES_DIRECTOR 全公司。
     */
    public LocalDate queryLastOrderDate(Long productId) {
        Long restrictedRepId = getRestrictedRepId();
        if (restrictedRepId != null) {
            if (restrictedRepId < 0) return null; // 拒绝
            LocalDate d = newLastOrderDate(productId, restrictedRepId, null);
            if (d != null) return d;
            LAST_DATA_SOURCE.set(DS_LEGACY);
            return orderRepository.findLastOrderDateByProductAndRep(productId, restrictedRepId);
        }
        Long restrictedRegionId = getRestrictedRegionId();
        if (restrictedRegionId != null) {
            if (restrictedRegionId < 0) return null; // 拒绝
            LocalDate d = newLastOrderDate(productId, null, restrictedRegionId);
            if (d != null) return d;
            LAST_DATA_SOURCE.set(DS_LEGACY);
            return orderRepository.findLastOrderDateByProductAndRegion(productId, restrictedRegionId);
        }
        LocalDate d = newLastOrderDate(productId, null, null);
        if (d != null) return d;
        LAST_DATA_SOURCE.set(DS_LEGACY);
        return orderRepository.findLastOrderDateByProduct(productId);
    }

    /**
     * 查询已完成订单数——按角色过滤：
     * SALES_REP 仅本人；SALES_MANAGER 本大区；SALES_DIRECTOR 全公司。
     */
    public Long queryOrderCount(Long regionId, LocalDate start, LocalDate end) {
        Long restrictedRepId = getRestrictedRepId();
        if (restrictedRepId != null) {
            if (restrictedRepId < 0) return 0L; // 拒绝
            if (newFactsAvailable(start, end, restrictedRepId, null)) {
                LAST_DATA_SOURCE.set(DS_NEW);
                return newOrderCount(start, end, restrictedRepId, null);
            }
            LAST_DATA_SOURCE.set(DS_LEGACY);
            return orderRepository.countCompletedByRep(restrictedRepId, start, end);
        }

        Long restrictedRegionId = getRestrictedRegionId();
        if (restrictedRegionId != null) {
            if (restrictedRegionId < 0) return 0L; // 拒绝
            regionId = restrictedRegionId; // 强制限定本大区
        }
        if (newFactsAvailable(start, end, null, regionId)) {
            LAST_DATA_SOURCE.set(DS_NEW);
            return newOrderCount(start, end, null, regionId);
        }
        LAST_DATA_SOURCE.set(DS_LEGACY);
        if (regionId == null) {
            return orderRepository.countCompleted(start, end);
        }
        return orderRepository.countCompletedByRegion(regionId, start, end);
    }

    /**
     * 退货率——已加角色过滤。
     *   - SALES_REP   仅本人
     *   - SALES_MANAGER 限定本大区
     *   - SALES_DIRECTOR 全部
     */
    public List<Object[]> queryRefundRates(LocalDate start, LocalDate end) {
        Long restrictedRepId = getRestrictedRepId();
        if (restrictedRepId != null) {
            if (restrictedRepId < 0) return Collections.emptyList(); // 拒绝
            if (tobOrdersAvailable(start, end, restrictedRepId, null)) {
                LAST_DATA_SOURCE.set(DS_NEW);
                return newRefundRates(start, end, restrictedRepId, null);
            }
            LAST_DATA_SOURCE.set(DS_LEGACY);
            return orderRepository.findRefundRateByRepSelf(restrictedRepId, start, end);
        }

        Long restrictedRegionId = getRestrictedRegionId();
        if (restrictedRegionId != null) {
            if (restrictedRegionId < 0) return Collections.emptyList(); // 拒绝
            if (tobOrdersAvailable(start, end, null, restrictedRegionId)) {
                LAST_DATA_SOURCE.set(DS_NEW);
                return newRefundRates(start, end, null, restrictedRegionId);
            }
            LAST_DATA_SOURCE.set(DS_LEGACY);
            return orderRepository.findRefundRateByRegion(restrictedRegionId, start, end);
        }

        if (tobOrdersAvailable(start, end, null, null)) {
            LAST_DATA_SOURCE.set(DS_NEW);
            return newRefundRates(start, end, null, null);
        }
        LAST_DATA_SOURCE.set(DS_LEGACY);
        return orderRepository.findRefundRateByRep(start, end);
    }

    // ============================================================
    // 新事实层：财务发票 fin_invoice + ToB 销售订单 sales_order
    // 规则：指定周期/范围内有财务发票（AR）时优先使用新口径；
    // 无新数据时降级旧 3C sales_order 口径，并通过 lastDataSource()/dataSourceHint() 标注。
    // 权限范围沿用上游已裁剪的 repId / regionId，不再另开全量查询。
    // ============================================================

    private boolean newFactsAvailable(LocalDate start, LocalDate end, Long repId, Long regionId) {
        if (jdbcTemplate == null) return false;
        try {
            StringBuilder sql = new StringBuilder("""
                    SELECT COUNT(*) FROM public.fin_invoice i
                    WHERE i.issue_date BETWEEN ? AND ?
                      AND i.status NOT IN ('CANCELLED')
                      AND COALESCE(i.invoice_type, 'AR') = 'AR'
                    """);
            List<Object> params = new ArrayList<>();
            params.add(start);
            params.add(end);
            appendNewScope(sql, params, "i", repId, regionId);
            Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
            return count != null && count > 0;
        } catch (Exception e) {
            log.warn("查询新销售事实层失败，降级旧 sales_order 口径: {}", e.getMessage());
            return false;
        }
    }

    private boolean tobOrdersAvailable(LocalDate start, LocalDate end, Long repId, Long regionId) {
        if (jdbcTemplate == null) return false;
        try {
            StringBuilder sql = new StringBuilder("""
                    SELECT COUNT(*) FROM sales.sales_order o
                    WHERE o.order_date BETWEEN ? AND ?
                      AND o.status IN ('COMPLETED', 'REFUNDED')
                      AND COALESCE(o.data_source, 'TOB') <> 'LEGACY_3C_DEMO'
                    """);
            List<Object> params = new ArrayList<>();
            params.add(start);
            params.add(end);
            appendNewScope(sql, params, "o", repId, regionId);
            Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
            return count != null && count > 0;
        } catch (Exception e) {
            log.warn("查询 ToB 订单事实失败，降级旧 sales_order 口径: {}", e.getMessage());
            return false;
        }
    }

    private void appendNewScope(StringBuilder sql, List<Object> params, String alias,
                                Long repId, Long regionId) {
        if (repId != null) {
            sql.append(" AND ").append(alias).append(".rep_id = ?");
            params.add(repId);
        } else if (regionId != null) {
            sql.append(" AND ").append(alias).append(".region_id = ?");
            params.add(regionId);
        }
    }

    private BigDecimal newTotalAmount(LocalDate start, LocalDate end, Long repId, Long regionId) {
        StringBuilder sql = new StringBuilder("""
                SELECT COALESCE(SUM(x.amt), 0) FROM (
                    SELECT i.amount AS amt FROM public.fin_invoice i
                    WHERE i.issue_date BETWEEN ? AND ?
                      AND i.status NOT IN ('CANCELLED')
                      AND COALESCE(i.invoice_type, 'AR') = 'AR'
                """);
        List<Object> params = new ArrayList<>();
        params.add(start);
        params.add(end);
        appendNewScope(sql, params, "i", repId, regionId);
        sql.append("""
                    UNION ALL
                    SELECT -c.amount AS amt FROM fin.credit_note c
                    LEFT JOIN public.fin_invoice ci ON ci.id = c.invoice_id
                    WHERE c.credit_date BETWEEN ? AND ? AND c.status = 'ISSUED'
                """);
        params.add(start);
        params.add(end);
        appendNewScope(sql, params, "ci", repId, regionId);
        sql.append(") x");
        BigDecimal value = jdbcTemplate.queryForObject(sql.toString(), BigDecimal.class, params.toArray());
        return value == null ? BigDecimal.ZERO : value;
    }

    private List<SalesOrder> queryNewOrders(LocalDate start, LocalDate end, Long repId, Long regionId) {
        StringBuilder sql = new StringBuilder("""
                SELECT i.id AS invoice_id, i.invoice_no, i.rep_id, i.region_id, i.drug_id AS product_id,
                       i.amount, i.cost_amount, i.issue_date, i.status AS invoice_status,
                       i.sales_order_id, o.order_no, o.quantity AS order_qty, o.unit_price,
                       o.customer_name AS order_customer, o.status AS order_status,
                       c.name AS customer_name
                FROM public.fin_invoice i
                LEFT JOIN sales.sales_order o ON o.id = i.sales_order_id
                LEFT JOIN public.md_customer c ON c.id = i.customer_id
                WHERE i.issue_date BETWEEN ? AND ?
                  AND i.status NOT IN ('CANCELLED')
                  AND COALESCE(i.invoice_type, 'AR') = 'AR'
                """);
        List<Object> params = new ArrayList<>();
        params.add(start);
        params.add(end);
        appendNewScope(sql, params, "i", repId, regionId);
        sql.append(" ORDER BY i.issue_date DESC, i.id DESC");
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql.toString(), params.toArray());
        List<SalesOrder> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            SalesOrder order = new SalesOrder();
            Long invoiceId = asLong(row.get("invoice_id"));
            Long salesOrderId = asLong(row.get("sales_order_id"));
            order.setId(salesOrderId != null ? salesOrderId : invoiceId);
            order.setOrderNo(strOr(row.get("order_no"), strOr(row.get("invoice_no"), "INV#" + invoiceId)));
            order.setRepId(asLong(row.get("rep_id")));
            order.setProductId(asLong(row.get("product_id")));
            order.setRegionId(asLong(row.get("region_id")));
            order.setCustomerName(strOr(row.get("order_customer"), strOr(row.get("customer_name"), "未知客户")));
            Integer qty = row.get("order_qty") == null ? null : asInt(row.get("order_qty"));
            BigDecimal amount = dec(row.get("amount"));
            BigDecimal cost = dec(row.get("cost_amount"));
            order.setQuantity(qty == null ? 1 : qty);
            order.setUnitPrice(row.get("unit_price") == null ? amount : dec(row.get("unit_price")));
            order.setAmount(amount);
            order.setCost(cost);
            order.setProfit(amount.subtract(cost));
            String orderStatus = row.get("order_status") == null ? "" : String.valueOf(row.get("order_status")).toUpperCase();
            String invoiceStatus = row.get("invoice_status") == null ? "" : String.valueOf(row.get("invoice_status")).toUpperCase();
            order.setStatus("REFUNDED".equals(orderStatus) ? "REFUNDED"
                    : ("CANCELLED".equals(invoiceStatus) ? "CANCELLED" : "COMPLETED"));
            order.setOrderDate(toLocalDate(row.get("issue_date")));
            order.setCreatedAt(null);
            result.add(order);
        }
        return result;
    }

    private List<Object[]> newRepRanking(LocalDate start, LocalDate end, Long repId, Long regionId) {
        StringBuilder sql = new StringBuilder("""
                SELECT i.rep_id, SUM(i.amount) AS total
                FROM public.fin_invoice i
                WHERE i.issue_date BETWEEN ? AND ?
                  AND i.status NOT IN ('CANCELLED')
                  AND COALESCE(i.invoice_type, 'AR') = 'AR'
                """);
        List<Object> params = new ArrayList<>();
        params.add(start);
        params.add(end);
        appendNewScope(sql, params, "i", repId, regionId);
        sql.append(" GROUP BY i.rep_id ORDER BY total DESC");
        List<Object[]> out = new ArrayList<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList(sql.toString(), params.toArray())) {
            out.add(new Object[]{row.get("rep_id"), row.get("total")});
        }
        return out;
    }

    private List<Object[]> newRegionRanking(LocalDate start, LocalDate end, Long regionId) {
        StringBuilder sql = new StringBuilder("""
                SELECT i.region_id, SUM(i.amount) AS total
                FROM public.fin_invoice i
                WHERE i.issue_date BETWEEN ? AND ?
                  AND i.status NOT IN ('CANCELLED')
                  AND COALESCE(i.invoice_type, 'AR') = 'AR'
                """);
        List<Object> params = new ArrayList<>();
        params.add(start);
        params.add(end);
        appendNewScope(sql, params, "i", null, regionId);
        sql.append(" GROUP BY i.region_id ORDER BY total DESC");
        List<Object[]> out = new ArrayList<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList(sql.toString(), params.toArray())) {
            out.add(new Object[]{row.get("region_id"), row.get("total")});
        }
        return out;
    }

    private List<Object[]> newProductRanking(LocalDate start, LocalDate end, Long repId, Long regionId) {
        StringBuilder sql = new StringBuilder("""
                SELECT i.drug_id AS product_id, SUM(i.amount) AS total,
                       COALESCE(SUM(o.quantity), 0) AS qty
                FROM public.fin_invoice i
                LEFT JOIN sales.sales_order o ON o.id = i.sales_order_id
                WHERE i.issue_date BETWEEN ? AND ?
                  AND i.status NOT IN ('CANCELLED')
                  AND COALESCE(i.invoice_type, 'AR') = 'AR'
                """);
        List<Object> params = new ArrayList<>();
        params.add(start);
        params.add(end);
        appendNewScope(sql, params, "i", repId, regionId);
        sql.append(" GROUP BY i.drug_id ORDER BY total DESC");
        List<Object[]> out = new ArrayList<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList(sql.toString(), params.toArray())) {
            out.add(new Object[]{row.get("product_id"), row.get("total"), row.get("qty")});
        }
        return out;
    }

    private List<Object[]> newMonthlyTrend(LocalDate start, LocalDate end, Long repId, Long regionId) {
        StringBuilder sql = new StringBuilder("""
                SELECT to_char(i.issue_date, 'YYYY-MM') AS month, SUM(i.amount) AS total,
                       COUNT(*) AS order_count
                FROM public.fin_invoice i
                WHERE i.issue_date BETWEEN ? AND ?
                  AND i.status NOT IN ('CANCELLED')
                  AND COALESCE(i.invoice_type, 'AR') = 'AR'
                """);
        List<Object> params = new ArrayList<>();
        params.add(start);
        params.add(end);
        appendNewScope(sql, params, "i", repId, regionId);
        sql.append(" GROUP BY month ORDER BY month");
        List<Object[]> out = new ArrayList<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList(sql.toString(), params.toArray())) {
            out.add(new Object[]{row.get("month"), row.get("total"), row.get("order_count")});
        }
        return out;
    }

    private Long newOrderCount(LocalDate start, LocalDate end, Long repId, Long regionId) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*) FROM public.fin_invoice i
                WHERE i.issue_date BETWEEN ? AND ?
                  AND i.status NOT IN ('CANCELLED')
                  AND COALESCE(i.invoice_type, 'AR') = 'AR'
                """);
        List<Object> params = new ArrayList<>();
        params.add(start);
        params.add(end);
        appendNewScope(sql, params, "i", repId, regionId);
        Long count = jdbcTemplate.queryForObject(sql.toString(), Long.class, params.toArray());
        return count == null ? 0L : count;
    }

    private List<Object[]> newRefundRates(LocalDate start, LocalDate end, Long repId, Long regionId) {
        StringBuilder sql = new StringBuilder("""
                SELECT o.rep_id,
                       SUM(CASE WHEN o.status = 'REFUNDED' THEN 1 ELSE 0 END) AS refunded,
                       COUNT(*) AS total
                FROM sales.sales_order o
                WHERE o.order_date BETWEEN ? AND ?
                  AND o.status IN ('COMPLETED', 'REFUNDED')
                  AND COALESCE(o.data_source, 'TOB') <> 'LEGACY_3C_DEMO'
                """);
        List<Object> params = new ArrayList<>();
        params.add(start);
        params.add(end);
        appendNewScope(sql, params, "o", repId, regionId);
        sql.append(" GROUP BY o.rep_id");
        List<Object[]> out = new ArrayList<>();
        for (Map<String, Object> row : jdbcTemplate.queryForList(sql.toString(), params.toArray())) {
            out.add(new Object[]{row.get("rep_id"), row.get("refunded"), row.get("total")});
        }
        return out;
    }

    private LocalDate newLastOrderDate(Long productId, Long repId, Long regionId) {
        if (jdbcTemplate == null) return null;
        try {
            StringBuilder sql = new StringBuilder("""
                    SELECT MAX(i.issue_date) FROM public.fin_invoice i
                    WHERE i.drug_id = ?
                      AND i.status NOT IN ('CANCELLED')
                      AND COALESCE(i.invoice_type, 'AR') = 'AR'
                    """);
            List<Object> params = new ArrayList<>();
            params.add(productId);
            appendNewScope(sql, params, "i", repId, regionId);
            Object value = jdbcTemplate.queryForObject(sql.toString(), Object.class, params.toArray());
            LocalDate date = toLocalDate(value);
            if (date != null) LAST_DATA_SOURCE.set(DS_NEW);
            return date;
        } catch (Exception e) {
            log.warn("查询新事实最后开票日期失败，降级旧口径: {}", e.getMessage());
            return null;
        }
    }

    /**
     * 销售目标优先读取新绩效目标表 perf.sales_target_plan；无数据时返回 null，
     * 由调用方决定是否降级旧 sales.sales_target。专员不计算目标达成率，经理强制本大区。
     */
    public BigDecimal queryTargetAmount(LocalDate start, LocalDate end, Long regionId) {
        if (jdbcTemplate == null) return null;
        UserContext.UserInfo u = UserContext.get();
        if (u == null || u.role() == null || !VALID_ROLES.contains(u.role())) return null;
        if ("SALES_REP".equals(u.role())) return null;
        Long effectiveRegion;
        if ("SALES_MANAGER".equals(u.role())) {
            if (u.regionId() == null) return null;
            effectiveRegion = u.regionId();
        } else {
            effectiveRegion = regionId;
        }
        try {
            StringBuilder where = new StringBuilder("""
                    WHERE period_month BETWEEN date_trunc('month', ?)::date AND date_trunc('month', ?)::date
                      AND status = 'ACTIVE'
                    """);
            List<Object> params = new ArrayList<>();
            params.add(start);
            params.add(end);
            if (effectiveRegion != null) {
                where.append(" AND region_id = ?");
                params.add(effectiveRegion);
            }
            Long count = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM perf.sales_target_plan " + where, Long.class, params.toArray());
            if (count == null || count == 0) {
                LAST_DATA_SOURCE.set(DS_LEGACY);
                return null;
            }
            BigDecimal sum = jdbcTemplate.queryForObject(
                    "SELECT COALESCE(SUM(target_revenue), 0) FROM perf.sales_target_plan " + where,
                    BigDecimal.class, params.toArray());
            LAST_DATA_SOURCE.set(DS_NEW);
            return sum == null ? BigDecimal.ZERO : sum;
        } catch (Exception e) {
            log.warn("查询新销售目标表失败，降级旧目标口径: {}", e.getMessage());
            return null;
        }
    }

    private Long asLong(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.longValue();
        try {
            return Long.valueOf(String.valueOf(o));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Integer asInt(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.intValue();
        try {
            return Integer.valueOf(String.valueOf(o));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private BigDecimal dec(Object o) {
        if (o == null || String.valueOf(o).isBlank()) return BigDecimal.ZERO;
        try {
            return new BigDecimal(String.valueOf(o));
        } catch (NumberFormatException e) {
            return BigDecimal.ZERO;
        }
    }

    private String strOr(Object o, String def) {
        if (o == null) return def;
        String s = String.valueOf(o);
        return s.isBlank() ? def : s;
    }

    private LocalDate toLocalDate(Object o) {
        if (o == null) return null;
        if (o instanceof LocalDate d) return d;
        if (o instanceof java.sql.Date d) return d.toLocalDate();
        if (o instanceof java.sql.Timestamp t) return t.toLocalDateTime().toLocalDate();
        if (o instanceof java.time.LocalDateTime t) return t.toLocalDate();
        try {
            String s = String.valueOf(o);
            return LocalDate.parse(s.length() >= 10 ? s.substring(0, 10) : s);
        } catch (Exception e) {
            return null;
        }
    }

    // ============================================================
    // 辅助查询（名称解析）
    // ============================================================

    public String getRepName(Long repId) {
        if (repId == null || !canAccessRep(repId)) {
            return "未知销售员";
        }
        return repRepository.findById(repId)
                .map(SalesRep::getName)
                .orElse("未知销售员");
    }

    /**
     * 判断当前用户是否有权查看指定销售员的信息，防止通过 repId 探测他人姓名。
     */
    private boolean canAccessRep(Long repId) {
        Long restrictedRepId = getRestrictedRepId();
        if (restrictedRepId != null) {
            return restrictedRepId > 0 && restrictedRepId.equals(repId);
        }
        Long restrictedRegionId = getRestrictedRegionId();
        if (restrictedRegionId != null) {
            if (restrictedRegionId < 0) return false;
            return repRepository.findById(repId)
                    .map(rep -> restrictedRegionId.equals(rep.getRegionId()))
                    .orElse(false);
        }
        return UserContext.isDirector();
    }

    public String getRegionName(Long regionId) {
        return regionRepository.findById(regionId)
                .map(r -> r.getName())
                .orElse("未知大区");
    }

    /**
     * 根据大区名称查询大区 ID。
     * 不使用 @Cacheable：Hibernate 对小 ID 值返回 Integer，
     * Spring CGLIB 代理在缓存拦截时强转 Integer→Long 会抛 ClassCastException，
     * 改用 ConcurrentHashMap 手动缓存，彻底绕开 CGLIB 类型强转问题。
     */
    private static final java.util.concurrent.ConcurrentHashMap<String, Long> REGION_ID_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    public Long getRegionIdByName(String regionName) {
        return REGION_ID_CACHE.computeIfAbsent(regionName, name ->
                regionRepository.findByName(name)
                        .map(r -> {
                            Object id = r.getId();
                            return id instanceof Number ? ((Number) id).longValue() : null;
                        })
                        .orElse(null)
        );
    }

    /**
     * 用于 SpEL 缓存 key 的用户标识——避免缓存污染。
     * 格式：{role}:{userId}:{repId}:{regionId}
     * 缺少上下文时直接拒绝，避免匿名/丢上下文请求读写他人缓存。
     */
    public String userCacheKey() {
        UserContext.UserInfo u = UserContext.get();
        if (u == null || u.userId() == null || u.role() == null) {
            throw new SecurityException("缺少用户上下文，拒绝访问缓存");
        }
        return String.format("%s:%s:%s:%s",
                u.role(),
                u.userId(),
                u.repId() == null ? "0" : u.repId(),
                u.regionId() == null ? "0" : u.regionId());
    }
}
