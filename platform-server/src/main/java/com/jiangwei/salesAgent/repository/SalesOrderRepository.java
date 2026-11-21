package com.jiangwei.salesAgent.repository;

import com.jiangwei.salesAgent.entity.SalesOrder;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Repository
public interface SalesOrderRepository extends JpaRepository<SalesOrder, Long> {

    List<SalesOrder> findByRepIdAndOrderDateBetween(Long repId, LocalDate start, LocalDate end);

    List<SalesOrder> findByRegionIdAndOrderDateBetween(Long regionId, LocalDate start, LocalDate end);

    List<SalesOrder> findByProductIdAndOrderDateBetween(Long productId, LocalDate start, LocalDate end);

    @Query("SELECT COALESCE(SUM(o.amount), 0) FROM SalesOrder o " +
           "WHERE o.regionId = :regionId AND o.status = 'COMPLETED' " +
           "AND o.orderDate BETWEEN :start AND :end")
    BigDecimal sumAmountByRegion(@Param("regionId") Long regionId,
                                  @Param("start") LocalDate start,
                                  @Param("end") LocalDate end);

    @Query("SELECT COALESCE(SUM(o.amount), 0) FROM SalesOrder o " +
           "WHERE o.repId = :repId AND o.status = 'COMPLETED' " +
           "AND o.orderDate BETWEEN :start AND :end")
    BigDecimal sumAmountByRep(@Param("repId") Long repId,
                               @Param("start") LocalDate start,
                               @Param("end") LocalDate end);

    @Query("SELECT o.repId, SUM(o.amount) AS total FROM SalesOrder o " +
           "WHERE o.status = 'COMPLETED' AND o.orderDate BETWEEN :start AND :end " +
           "GROUP BY o.repId ORDER BY total DESC")
    List<Object[]> findRepRanking(@Param("start") LocalDate start,
                                   @Param("end") LocalDate end);

    /** 带 regionId 过滤的排名（用于 SALES_MANAGER 限定本大区） */
    @Query("SELECT o.repId, SUM(o.amount) AS total FROM SalesOrder o " +
           "WHERE o.status = 'COMPLETED' AND o.orderDate BETWEEN :start AND :end " +
           "AND o.regionId = :regionId " +
           "GROUP BY o.repId ORDER BY total DESC")
    List<Object[]> findRepRankingByRegion(@Param("regionId") Long regionId,
                                          @Param("start") LocalDate start,
                                          @Param("end") LocalDate end);

    /** SALES_REP 专用：仅查本人 */
    @Query("SELECT o.repId, SUM(o.amount) AS total FROM SalesOrder o " +
           "WHERE o.status = 'COMPLETED' AND o.orderDate BETWEEN :start AND :end " +
           "AND o.repId = :repId " +
           "GROUP BY o.repId")
    List<Object[]> findRepRankingByRep(@Param("repId") Long repId,
                                       @Param("start") LocalDate start,
                                       @Param("end") LocalDate end);

    @Query("SELECT o.regionId, SUM(o.amount) AS total FROM SalesOrder o " +
           "WHERE o.status = 'COMPLETED' AND o.orderDate BETWEEN :start AND :end " +
           "GROUP BY o.regionId ORDER BY total DESC")
    List<Object[]> findRegionRanking(@Param("start") LocalDate start,
                                      @Param("end") LocalDate end);

    /** SALES_REP 专用：本人所在大区排名（单条） */
    @Query("SELECT o.regionId, SUM(o.amount) AS total FROM SalesOrder o " +
           "WHERE o.status = 'COMPLETED' AND o.orderDate BETWEEN :start AND :end " +
           "AND o.regionId = :regionId " +
           "GROUP BY o.regionId")
    List<Object[]> findRegionRankingByRegion(@Param("regionId") Long regionId,
                                             @Param("start") LocalDate start,
                                             @Param("end") LocalDate end);

    @Query("SELECT o.productId, SUM(o.amount) AS total, SUM(o.quantity) AS qty " +
           "FROM SalesOrder o WHERE o.status = 'COMPLETED' " +
           "AND o.orderDate BETWEEN :start AND :end " +
           "GROUP BY o.productId ORDER BY total DESC")
    List<Object[]> findProductRanking(@Param("start") LocalDate start,
                                       @Param("end") LocalDate end);

    /** SALES_REP/MANAGER 专用：限定 regionId 内的产品排名 */
    @Query("SELECT o.productId, SUM(o.amount) AS total, SUM(o.quantity) AS qty " +
           "FROM SalesOrder o WHERE o.status = 'COMPLETED' " +
           "AND o.orderDate BETWEEN :start AND :end " +
           "AND o.regionId = :regionId " +
           "GROUP BY o.productId ORDER BY total DESC")
    List<Object[]> findProductRankingByRegion(@Param("regionId") Long regionId,
                                              @Param("start") LocalDate start,
                                              @Param("end") LocalDate end);

    @Query(value = "SELECT to_char(order_date, 'YYYY-MM') AS month, " +
                   "SUM(amount) AS total, COUNT(*) AS order_count " +
                   "FROM sales.sales_order WHERE status = 'COMPLETED' " +
                   "AND (CAST(:regionId AS BIGINT) IS NULL OR region_id = :regionId) " +
                   "AND order_date BETWEEN :start AND :end " +
                   "GROUP BY month ORDER BY month",
           nativeQuery = true)
    List<Object[]> findMonthlyTrend(@Param("regionId") Long regionId,
                                     @Param("start") LocalDate start,
                                     @Param("end") LocalDate end);

    @Query("SELECT MAX(o.orderDate) FROM SalesOrder o " +
           "WHERE o.productId = :productId AND o.status = 'COMPLETED'")
    LocalDate findLastOrderDateByProduct(@Param("productId") Long productId);

    @Query("SELECT o.repId, " +
           "SUM(CASE WHEN o.status = 'REFUNDED' THEN 1 ELSE 0 END) AS refunded, " +
           "COUNT(o) AS total " +
           "FROM SalesOrder o WHERE o.orderDate BETWEEN :start AND :end " +
           "GROUP BY o.repId")
    List<Object[]> findRefundRateByRep(@Param("start") LocalDate start,
                                        @Param("end") LocalDate end);

    /** SALES_REP 专用：仅查本人 */
    @Query("SELECT o.repId, " +
           "SUM(CASE WHEN o.status = 'REFUNDED' THEN 1 ELSE 0 END) AS refunded, " +
           "COUNT(o) AS total " +
           "FROM SalesOrder o WHERE o.orderDate BETWEEN :start AND :end " +
           "AND o.repId = :repId " +
           "GROUP BY o.repId")
    List<Object[]> findRefundRateByRepSelf(@Param("repId") Long repId,
                                            @Param("start") LocalDate start,
                                            @Param("end") LocalDate end);

    /** SALES_MANAGER 专用：限定 regionId */
    @Query("SELECT o.repId, " +
           "SUM(CASE WHEN o.status = 'REFUNDED' THEN 1 ELSE 0 END) AS refunded, " +
           "COUNT(o) AS total " +
           "FROM SalesOrder o WHERE o.orderDate BETWEEN :start AND :end " +
           "AND o.regionId = :regionId " +
           "GROUP BY o.repId")
    List<Object[]> findRefundRateByRegion(@Param("regionId") Long regionId,
                                            @Param("start") LocalDate start,
                                            @Param("end") LocalDate end);

    @Query("SELECT COUNT(o) FROM SalesOrder o " +
           "WHERE o.regionId = :regionId AND o.status = 'COMPLETED' " +
           "AND o.orderDate BETWEEN :start AND :end")
    Long countCompletedByRegion(@Param("regionId") Long regionId,
                                 @Param("start") LocalDate start,
                                 @Param("end") LocalDate end);

    /** SALES_REP 专用：仅统计本人已完成订单数 */
    @Query("SELECT COUNT(o) FROM SalesOrder o " +
           "WHERE o.repId = :repId AND o.status = 'COMPLETED' " +
           "AND o.orderDate BETWEEN :start AND :end")
    Long countCompletedByRep(@Param("repId") Long repId,
                             @Param("start") LocalDate start,
                             @Param("end") LocalDate end);

    /** SALES_DIRECTOR 专用：全公司已完成订单数 */
    @Query("SELECT COUNT(o) FROM SalesOrder o " +
           "WHERE o.status = 'COMPLETED' AND o.orderDate BETWEEN :start AND :end")
    Long countCompleted(@Param("start") LocalDate start,
                        @Param("end") LocalDate end);

    /** SALES_REP 专用：仅统计本人的产品排名 */
    @Query("SELECT o.productId, SUM(o.amount) AS total, SUM(o.quantity) AS qty " +
           "FROM SalesOrder o WHERE o.status = 'COMPLETED' " +
           "AND o.orderDate BETWEEN :start AND :end " +
           "AND o.repId = :repId " +
           "GROUP BY o.productId ORDER BY total DESC")
    List<Object[]> findProductRankingByRep(@Param("repId") Long repId,
                                           @Param("start") LocalDate start,
                                           @Param("end") LocalDate end);

    /** SALES_REP 专用：仅统计本人的月度趋势 */
    @Query(value = "SELECT to_char(order_date, 'YYYY-MM') AS month, " +
                   "SUM(amount) AS total, COUNT(*) AS order_count " +
                   "FROM sales.sales_order WHERE status = 'COMPLETED' " +
                   "AND rep_id = :repId " +
                   "AND order_date BETWEEN :start AND :end " +
                   "GROUP BY month ORDER BY month",
           nativeQuery = true)
    List<Object[]> findMonthlyTrendByRep(@Param("repId") Long repId,
                                         @Param("start") LocalDate start,
                                         @Param("end") LocalDate end);

    /** SALES_REP 专用：本人对某产品的最后出单日期 */
    @Query("SELECT MAX(o.orderDate) FROM SalesOrder o " +
           "WHERE o.productId = :productId AND o.repId = :repId AND o.status = 'COMPLETED'")
    LocalDate findLastOrderDateByProductAndRep(@Param("productId") Long productId,
                                                @Param("repId") Long repId);

    /** SALES_MANAGER 专用：本大区对某产品的最后出单日期 */
    @Query("SELECT MAX(o.orderDate) FROM SalesOrder o " +
           "WHERE o.productId = :productId AND o.regionId = :regionId AND o.status = 'COMPLETED'")
    LocalDate findLastOrderDateByProductAndRegion(@Param("productId") Long productId,
                                                   @Param("regionId") Long regionId);
}
