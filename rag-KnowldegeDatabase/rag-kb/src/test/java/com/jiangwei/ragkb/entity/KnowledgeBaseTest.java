package com.jiangwei.ragkb.entity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * KnowledgeBase 实体单元测试。
 */
@DisplayName("KnowledgeBase 实体测试")
class KnowledgeBaseTest {

    private KnowledgeBase kb;

    @BeforeEach
    void setUp() {
        kb = new KnowledgeBase();
    }

    @Test
    @DisplayName("新建知识库默认isPublic为false")
    void testNewKbIsPublicShouldBeFalse() {
        assertEquals(false, kb.getIsPublic());
    }

    @Test
    @DisplayName("新建知识库默认isDeleted为false")
    void testNewKbIsDeletedShouldBeFalse() {
        assertEquals(false, kb.getIsDeleted());
    }

    @Test
    @DisplayName("新建知识库id为null")
    void testNewKbIdShouldBeNull() {
        assertNull(kb.getId());
    }

    @Test
    @DisplayName("新建知识库createdAt/updatedAt为null")
    void testNewKbTimestampsShouldBeNull() {
        assertNull(kb.getCreatedAt());
        assertNull(kb.getUpdatedAt());
    }

    @Test
    @DisplayName("正常字段赋值")
    void testFieldAssignment() {
        LocalDateTime now = LocalDateTime.now();
        kb.setId(1L);
        kb.setName("技术知识库");
        kb.setDescription("技术规范文档");
        kb.setDepartmentId("TECH");
        kb.setIsPublic(true);
        kb.setCreatedBy(2L);
        kb.setCreatedAt(now);
        kb.setUpdatedAt(now);
        kb.setIsDeleted(false);

        assertEquals(1L, kb.getId());
        assertEquals("技术知识库", kb.getName());
        assertEquals("技术规范文档", kb.getDescription());
        assertEquals("TECH", kb.getDepartmentId());
        assertTrue(kb.getIsPublic());
        assertEquals(2L, kb.getCreatedBy());
        assertNotNull(kb.getCreatedAt());
    }

    @Test
    @DisplayName("description允许为null")
    void testDescriptionCanBeNull() {
        kb.setName("测试库");
        kb.setDescription(null);
        assertNull(kb.getDescription());
    }
}
