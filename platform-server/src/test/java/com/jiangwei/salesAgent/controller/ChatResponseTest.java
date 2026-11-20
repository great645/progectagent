package com.jiangwei.salesAgent.controller;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * ChatResponse DTO 测试。
 */
@DisplayName("ChatResponse DTO 测试")
class ChatResponseTest {

    @Test
    @DisplayName("record: 字段读取")
    void testRecordFields() {
        ChatResponse response = new ChatResponse("session-001", "你好", 123L);
        assertEquals("session-001", response.sessionId());
        assertEquals("你好", response.reply());
        assertEquals(123L, response.durationMs());
    }

    @Test
    @DisplayName("record: 字段相等性")
    void testRecordEquality() {
        ChatResponse a = new ChatResponse("s", "r", 100L);
        ChatResponse b = new ChatResponse("s", "r", 100L);
        ChatResponse c = new ChatResponse("s", "r", 200L);

        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertNotEquals(a, c);
    }

    @Test
    @DisplayName("record: durationMs 为 0 合法")
    void testZeroDuration() {
        ChatResponse response = new ChatResponse("s", "r", 0L);
        assertEquals(0L, response.durationMs());
    }
}
