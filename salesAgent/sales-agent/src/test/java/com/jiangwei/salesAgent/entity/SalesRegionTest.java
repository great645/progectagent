package com.jiangwei.salesAgent.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * SalesRegion 实体单元测试。
 */
@DisplayName("SalesRegion 实体测试")
class SalesRegionTest {

    @Test
    @DisplayName("新建实体默认字段均为 null")
    void testNewEntityFieldsAreNull() {
        SalesRegion region = new SalesRegion();
        assertNull(region.getId());
        assertNull(region.getName());
        assertNull(region.getParentRegionId());
        assertNull(region.getCreatedAt());
    }

    @Test
    @DisplayName("Lombok @Setter/@Getter 工作正常")
    void testSetterAndGetter() {
        SalesRegion region = new SalesRegion();
        region.setId(1L);
        region.setName("华东区");
        region.setParentRegionId(null);

        assertEquals(1L, region.getId());
        assertEquals("华东区", region.getName());
        assertNull(region.getParentRegionId());
    }

    @Test
    @DisplayName("支持子区域（parentRegionId 不为空）")
    void testParentRegionId() {
        SalesRegion region = new SalesRegion();
        region.setName("华东-上海");
        region.setParentRegionId(1L);
        assertEquals(1L, region.getParentRegionId());
    }

    @Test
    @DisplayName("@PrePersist: onCreate 触发时 createdAt 自动填充")
    void testPrePersistSetsCreatedAt() {
        SalesRegion region = new SalesRegion();
        assertNull(region.getCreatedAt());
        region.onCreate();
        assertNotNull(region.getCreatedAt());
    }
}
