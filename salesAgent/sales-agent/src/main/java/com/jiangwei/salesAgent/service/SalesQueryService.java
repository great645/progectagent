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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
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
@RequiredArgsConstructor
@Slf4j
public class SalesQueryService {

    private static final Set<String> VALID_ROLES = Set.of("SALES_REP", "SALES_MANAGER", "SALES_DIRECTOR");

    private final SalesOrderRepository orderRepository;
    private final SalesRepRepository repRepository;
    private final ProductRepository productRepository;
    private final SalesRegionRepository regionRepository;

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
            return orderRepository.sumAmountByRep(restrictedRepId, start, end);
        }

        Long restrictedRegionId = getRestrictedRegionId();
        if (restrictedRegionId != null) {
            if (restrictedRegionId < 0) return BigDecimal.ZERO; // 拒绝
            regionId = restrictedRegionId;
        }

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
            raw = orderRepository.findRepRankingByRep(restrictedRepId, start, end);
        } else {
            Long restrictedRegionId = getRestrictedRegionId();
            if (restrictedRegionId != null) {
                if (restrictedRegionId < 0) return Collections.emptyList(); // 拒绝
                raw = orderRepository.findRepRankingByRegion(restrictedRegionId, start, end);
            } else {
                raw = orderRepository.findRepRanking(start, end);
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
            raw = orderRepository.findRegionRankingByRegion(restrictedRegionId, start, end);
        } else {
            raw = orderRepository.findRegionRanking(start, end);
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
            raw = orderRepository.findProductRankingByRep(restrictedRepId, start, end);
        } else {
            Long restrictedRegionId = getRestrictedRegionId();
            if (restrictedRegionId != null) {
                if (restrictedRegionId < 0) return Collections.emptyList(); // 拒绝
                raw = orderRepository.findProductRankingByRegion(restrictedRegionId, start, end);
            } else {
                raw = orderRepository.findProductRanking(start, end);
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
            raw = orderRepository.findMonthlyTrendByRep(restrictedRepId, start, end);
        } else {
            Long restrictedRegionId = getRestrictedRegionId();
            Long effectiveRegionId;
            if (restrictedRegionId != null) {
                if (restrictedRegionId < 0) return Collections.emptyList(); // 拒绝
                effectiveRegionId = restrictedRegionId; // SALES_MANAGER 强制本大区
            } else {
                effectiveRegionId = regionId; // SALES_DIRECTOR 按入参
            }
            raw = orderRepository.findMonthlyTrend(effectiveRegionId, start, end);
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
            return orderRepository.findLastOrderDateByProductAndRep(productId, restrictedRepId);
        }
        Long restrictedRegionId = getRestrictedRegionId();
        if (restrictedRegionId != null) {
            if (restrictedRegionId < 0) return null; // 拒绝
            return orderRepository.findLastOrderDateByProductAndRegion(productId, restrictedRegionId);
        }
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
            return orderRepository.countCompletedByRep(restrictedRepId, start, end);
        }

        Long restrictedRegionId = getRestrictedRegionId();
        if (restrictedRegionId != null) {
            if (restrictedRegionId < 0) return 0L; // 拒绝
            regionId = restrictedRegionId; // 强制限定本大区
        }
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
            return orderRepository.findRefundRateByRepSelf(restrictedRepId, start, end);
        }

        Long restrictedRegionId = getRestrictedRegionId();
        if (restrictedRegionId != null) {
            if (restrictedRegionId < 0) return Collections.emptyList(); // 拒绝
            return orderRepository.findRefundRateByRegion(restrictedRegionId, start, end);
        }

        return orderRepository.findRefundRateByRep(start, end);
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
