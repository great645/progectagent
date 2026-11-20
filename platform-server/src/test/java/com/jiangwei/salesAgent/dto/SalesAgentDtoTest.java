package com.jiangwei.salesAgent.dto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * DTO record 测试。
 */
@DisplayName("SalesAgent DTO 测试")
class SalesAgentDtoTest {

    @Test
    @DisplayName("RepSalesDTO: 字段读取")
    void testRepSalesDto() {
        RepSalesDTO dto = new RepSalesDTO(1L, "张三", 1L, "华东区",
                new BigDecimal("1000.00"), 10);
        assertEquals(1L, dto.repId());
        assertEquals("张三", dto.repName());
        assertEquals(1L, dto.regionId());
        assertEquals("华东区", dto.regionName());
        assertEquals(0, dto.totalAmount().compareTo(new BigDecimal("1000.00")));
        assertEquals(10, dto.orderCount());
    }

    @Test
    @DisplayName("RepSalesDTO: 字段相等性")
    void testRepSalesDtoEquality() {
        RepSalesDTO a = new RepSalesDTO(1L, "x", 1L, "y", BigDecimal.ZERO, 0);
        RepSalesDTO b = new RepSalesDTO(1L, "x", 1L, "y", BigDecimal.ZERO, 0);
        RepSalesDTO c = new RepSalesDTO(2L, "x", 1L, "y", BigDecimal.ZERO, 0);

        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertNotEquals(a, c);
    }

    @Test
    @DisplayName("RegionSalesDTO: 字段读取")
    void testRegionSalesDto() {
        RegionSalesDTO dto = new RegionSalesDTO(1L, "华东区",
                new BigDecimal("5000"), 50, new BigDecimal("1000"));
        assertEquals(1L, dto.regionId());
        assertEquals("华东区", dto.regionName());
        assertEquals(50, dto.orderCount());
    }

    @Test
    @DisplayName("ProductSalesDTO: 字段读取")
    void testProductSalesDto() {
        ProductSalesDTO dto = new ProductSalesDTO(1L, "SKU-1", "手机",
                "数码产品", new BigDecimal("999"), 5);
        assertEquals(1L, dto.productId());
        assertEquals("SKU-1", dto.skuCode());
        assertEquals("手机", dto.productName());
        assertEquals(5, dto.totalQuantity());
    }

    @Test
    @DisplayName("MonthlyTrendDTO: 字段读取")
    void testMonthlyTrendDto() {
        MonthlyTrendDTO dto = new MonthlyTrendDTO("2026-01",
                new BigDecimal("1000"), 10);
        assertEquals("2026-01", dto.month());
        assertEquals(10, dto.orderCount());
    }

    @Test
    @DisplayName("AnomalyDTO: 字段读取")
    void testAnomalyDto() {
        AnomalyDTO dto = new AnomalyDTO("SPIKE", "HIGH", "华东区",
                "异常描述", "处理建议");
        assertEquals("SPIKE", dto.type());
        assertEquals("HIGH", dto.severity());
        assertEquals("华东区", dto.subject());
    }

    @Test
    @DisplayName("OrderSummaryDTO: 字段读取")
    void testOrderSummaryDto() {
        LocalDate today = LocalDate.now();
        OrderSummaryDTO dto = new OrderSummaryDTO("SO-001", "张三", "客户A",
                new BigDecimal("999"), "COMPLETED", today);
        assertEquals("SO-001", dto.orderNo());
        assertEquals("张三", dto.repName());
        assertEquals(today, dto.orderDate());
    }
}
