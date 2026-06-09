package com.jiangwei.salesAgent.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * ChatMemoryEntity 实体单元测试。
 */
@DisplayName("ChatMemoryEntity 实体测试")
class ChatMemoryEntityTest {

    @Test
    @DisplayName("新建实体默认字段均为 null")
    void testNewEntityFieldsAreNull() {
        ChatMemoryEntity entity = new ChatMemoryEntity();
        assertNull(entity.getId());
        assertNull(entity.getSessionId());
        assertNull(entity.getMessages());
        assertNull(entity.getUpdatedAt());
    }

    @Test
    @DisplayName("Lombok @Setter/@Getter 工作正常")
    void testSetterAndGetter() {
        ChatMemoryEntity entity = new ChatMemoryEntity();
        entity.setId(1L);
        entity.setSessionId("session-001");
        entity.setMessages("[]");

        assertEquals(1L, entity.getId());
        assertEquals("session-001", entity.getSessionId());
        assertEquals("[]", entity.getMessages());
    }

    @Test
    @DisplayName("@PrePersist + @PreUpdate: touch 触发时 updatedAt 自动填充")
    void testTouchSetsUpdatedAt() {
        ChatMemoryEntity entity = new ChatMemoryEntity();
        assertNull(entity.getUpdatedAt());
        entity.touch();
        assertNotNull(entity.getUpdatedAt());
    }

    @Test
    @DisplayName("messages 字段支持长文本")
    void testMessagesLongText() {
        ChatMemoryEntity entity = new ChatMemoryEntity();
        String longText = "x".repeat(10000);
        entity.setMessages(longText);
        assertEquals(10000, entity.getMessages().length());
    }
}
