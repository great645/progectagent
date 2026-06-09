package com.jiangwei.salesAgent.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * SalesOrder 实体单元测试。
 */
@DisplayName("SalesOrder 实体测试")
class SalesOrderTest {

    @Test
    @DisplayName("新建实体默认字段均为 null")
    void testNewEntityFieldsAreNull() {
        SalesOrder order = new SalesOrder();
        assertNull(order.getId());
        assertNull(order.getOrderNo());
        assertNull(order.getRepId());
        assertNull(order.getProductId());
        assertNull(order.getRegionId());
        assertNull(order.getCustomerName());
        assertNull(order.getQuantity());
        assertNull(order.getUnitPrice());
        assertNull(order.getAmount());
        assertNull(order.getCost());
        assertNull(order.getProfit());
        assertNull(order.getStatus());
        assertNull(order.getOrderDate());
        assertNull(order.getCreatedAt());
    }

    @Test
    @DisplayName("Lombok @Setter/@Getter 工作正常")
    void testSetterAndGetter() {
        SalesOrder order = new SalesOrder();
        LocalDate today = LocalDate.now();
        order.setId(100L);
        order.setOrderNo("SO-2026-0001");
        order.setRepId(5L);
        order.setProductId(8L);
        order.setRegionId(2L);
        order.setCustomerName("某科技公司");
        order.setQuantity(10);
        order.setUnitPrice(new BigDecimal("99.50"));
        order.setAmount(new BigDecimal("995.00"));
        order.setCost(new BigDecimal("500.00"));
        order.setProfit(new BigDecimal("495.00"));
        order.setStatus("COMPLETED");
        order.setOrderDate(today);

        assertEquals(100L, order.getId());
        assertEquals("SO-2026-0001", order.getOrderNo());
        assertEquals(5L, order.getRepId());
        assertEquals(8L, order.getProductId());
        assertEquals(2L, order.getRegionId());
        assertEquals("某科技公司", order.getCustomerName());
        assertEquals(10, order.getQuantity());
        assertEquals(today, order.getOrderDate());
    }

    @Test
    @DisplayName("@PrePersist: onCreate 触发时 createdAt 自动填充")
    void testPrePersistSetsCreatedAt() {
        SalesOrder order = new SalesOrder();
        assertNull(order.getCreatedAt());
        order.onCreate();
        assertNotNull(order.getCreatedAt());
    }

    @Test
    @DisplayName("status 字段支持 COMPLETED / REFUNDED / CANCELLED")
    void testStatusValues() {
        SalesOrder order = new SalesOrder();
        String[] statuses = {"COMPLETED", "REFUNDED", "CANCELLED"};
        for (String s : statuses) {
            order.setStatus(s);
            assertEquals(s, order.getStatus());
        }
    }

    @Test
    @DisplayName("amount/cost/profit 字段支持 2 位小数")
    void testDecimalPrecision() {
        SalesOrder order = new SalesOrder();
        order.setAmount(new BigDecimal("1234567890.12"));
        order.setCost(new BigDecimal("987654321.00"));
        order.setProfit(new BigDecimal("246913569.12"));

        assertEquals(new BigDecimal("1234567890.12"), order.getAmount());
        assertEquals(new BigDecimal("987654321.00"), order.getCost());
        assertEquals(new BigDecimal("246913569.12"), order.getProfit());
    }
}
