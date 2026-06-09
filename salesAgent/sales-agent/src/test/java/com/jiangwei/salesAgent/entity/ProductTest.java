package com.jiangwei.salesAgent.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Product 实体单元测试。
 */
@DisplayName("Product 实体测试")
class ProductTest {

    @Test
    @DisplayName("新建实体默认字段均为 null")
    void testNewEntityFieldsAreNull() {
        Product product = new Product();
        assertNull(product.getId());
        assertNull(product.getSkuCode());
        assertNull(product.getName());
        assertNull(product.getCategory());
        assertNull(product.getUnitPrice());
        assertNull(product.getCost());
        assertNull(product.getStatus());
        assertNull(product.getCreatedAt());
    }

    @Test
    @DisplayName("Lombok @Setter/@Getter 工作正常")
    void testSetterAndGetter() {
        Product product = new Product();
        product.setId(1L);
        product.setSkuCode("SKU-001");
        product.setName("无线蓝牙耳机");
        product.setCategory("数码产品");
        product.setUnitPrice(new BigDecimal("299.00"));
        product.setCost(new BigDecimal("120.50"));
        product.setStatus("ACTIVE");

        assertEquals(1L, product.getId());
        assertEquals("SKU-001", product.getSkuCode());
        assertEquals("无线蓝牙耳机", product.getName());
        assertEquals("数码产品", product.getCategory());
        assertEquals(new BigDecimal("299.00"), product.getUnitPrice());
        assertEquals(new BigDecimal("120.50"), product.getCost());
        assertEquals("ACTIVE", product.getStatus());
    }

    @Test
    @DisplayName("@PrePersist: onCreate 触发时 createdAt 自动填充")
    void testPrePersistSetsCreatedAt() {
        Product product = new Product();
        assertNull(product.getCreatedAt());
        product.onCreate();
        assertNotNull(product.getCreatedAt());
    }

    @Test
    @DisplayName("status 字段支持 ACTIVE 和 INACTIVE")
    void testStatusValues() {
        Product product = new Product();
        product.setStatus("ACTIVE");
        assertEquals("ACTIVE", product.getStatus());

        product.setStatus("INACTIVE");
        assertEquals("INACTIVE", product.getStatus());
    }

    @Test
    @DisplayName("category 字段支持四种品类")
    void testCategoryValues() {
        Product product = new Product();
        String[] categories = {"数码产品", "家用电器", "服装配饰", "其他"};
        for (String c : categories) {
            product.setCategory(c);
            assertEquals(c, product.getCategory());
        }
    }
}
