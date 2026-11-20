package com.jiangwei.ragkb.dto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RagResponse 测试。
 */
@DisplayName("RagResponse 测试")
class RagResponseTest {

    @Test
    @DisplayName("notFound 工厂方法生成标准未找到响应")
    void testNotFound() {
        RagResponse r = RagResponse.notFound();
        assertTrue(r.isNotFound());
        assertNotNull(r.getAnswer());
        assertNotNull(r.getSources());
        assertTrue(r.getSources().isEmpty());
    }

    @Test
    @DisplayName("notFound 响应包含引导性文案")
    void testNotFoundContentGuidance() {
        RagResponse r = RagResponse.notFound();
        assertTrue(r.getAnswer().contains("未找到"));
        assertTrue(r.getAnswer().contains("关键词"));
    }

    @Test
    @DisplayName("@Builder 正常构建")
    void testBuilder() {
        RagResponse.Source s = RagResponse.Source.builder()
                .chunkId(100L)
                .docId(1L)
                .pageNum(5)
                .excerpt("测试摘要")
                .score(0.95)
                .docName("员工手册.pdf")
                .build();
        RagResponse r = RagResponse.builder()
                .answer("回答内容")
                .sources(java.util.List.of(s))
                .latencyMs(500)
                .notFound(false)
                .build();
        assertEquals("回答内容", r.getAnswer());
        assertEquals(500, r.getLatencyMs());
        assertFalse(r.isNotFound());
        assertEquals(1, r.getSources().size());
        assertEquals(0.95, r.getSources().get(0).getScore());
    }

    @Test
    @DisplayName("@Data Setter/Getter")
    void testDataAnnotation() {
        RagResponse r = new RagResponse();
        r.setAnswer("a");
        r.setLatencyMs(100);
        r.setNotFound(true);
        r.setSources(java.util.List.of());
        assertEquals("a", r.getAnswer());
        assertEquals(100, r.getLatencyMs());
        assertTrue(r.isNotFound());
    }
}
