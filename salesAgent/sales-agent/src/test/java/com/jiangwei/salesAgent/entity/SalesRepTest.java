package com.jiangwei.salesAgent.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * SalesRep 实体单元测试。
 */
@DisplayName("SalesRep 实体测试")
class SalesRepTest {

    @Test
    @DisplayName("新建实体默认字段均为 null")
    void testNewEntityFieldsAreNull() {
        SalesRep rep = new SalesRep();
        assertNull(rep.getId());
        assertNull(rep.getName());
        assertNull(rep.getRegionId());
        assertNull(rep.getRole());
        assertNull(rep.getEmail());
        assertNull(rep.getCreatedAt());
    }

    @Test
    @DisplayName("Lombok @Setter/@Getter 工作正常")
    void testSetterAndGetter() {
        SalesRep rep = new SalesRep();
        rep.setId(1L);
        rep.setName("张三");
        rep.setRegionId(10L);
        rep.setRole("SALES_REP");
        rep.setEmail("zhangsan@example.com");

        assertEquals(1L, rep.getId());
        assertEquals("张三", rep.getName());
        assertEquals(10L, rep.getRegionId());
        assertEquals("SALES_REP", rep.getRole());
        assertEquals("zhangsan@example.com", rep.getEmail());
    }

    @Test
    @DisplayName("@PrePersist: onCreate 触发时 createdAt 自动填充")
    void testPrePersistSetsCreatedAt() {
        SalesRep rep = new SalesRep();
        assertNull(rep.getCreatedAt());
        rep.onCreate();
        assertNotNull(rep.getCreatedAt());
    }

    @Test
    @DisplayName("role 字段支持三种角色取值")
    void testRoleValues() {
        SalesRep rep = new SalesRep();
        rep.setRole("SALES_REP");
        assertEquals("SALES_REP", rep.getRole());

        rep.setRole("SALES_MANAGER");
        assertEquals("SALES_MANAGER", rep.getRole());

        rep.setRole("SALES_DIRECTOR");
        assertEquals("SALES_DIRECTOR", rep.getRole());
    }
}
