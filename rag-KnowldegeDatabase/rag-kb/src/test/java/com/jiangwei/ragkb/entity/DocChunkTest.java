package com.jiangwei.ragkb.entity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * DocChunk 实体单元测试。
 *
 * 重点测试 1024 维向量字段的存储与读取。
 */
@DisplayName("DocChunk 实体测试")
class DocChunkTest {

    private DocChunk chunk;

    @BeforeEach
    void setUp() {
        chunk = new DocChunk();
    }

    @Test
    @DisplayName("新建DocChunk默认tokenCount为0")
    void testNewChunkTokenCountShouldBeZero() {
        assertEquals(0, chunk.getTokenCount());
    }

    @Test
    @DisplayName("新建DocChunk各字段为null或默认值")
    void testNewChunkFields() {
        assertNull(chunk.getId());
        assertNull(chunk.getDocId());
        assertNull(chunk.getKbId());
        assertNull(chunk.getChunkIndex());
        assertNull(chunk.getContent());
        assertNull(chunk.getEmbedding());
        assertNull(chunk.getPageNum());
        assertNull(chunk.getSectionTitle());
        assertNull(chunk.getDocVersion());
    }

    @Test
    @DisplayName("正常字段赋值")
    void testFieldAssignment() {
        chunk.setId(1L);
        chunk.setDocId(10L);
        chunk.setKbId(2L);
        chunk.setChunkIndex(0);
        chunk.setContent("这是分块内容");
        chunk.setPageNum(5);
        chunk.setSectionTitle("1. 引言");
        chunk.setTokenCount(256);
        chunk.setDocVersion(1);

        assertEquals(1L, chunk.getId());
        assertEquals(10L, chunk.getDocId());
        assertEquals(2L, chunk.getKbId());
        assertEquals(0, chunk.getChunkIndex());
        assertEquals("这是分块内容", chunk.getContent());
        assertEquals(5, chunk.getPageNum());
        assertEquals("1. 引言", chunk.getSectionTitle());
        assertEquals(256, chunk.getTokenCount());
        assertEquals(1, chunk.getDocVersion());
    }

    @Test
    @DisplayName("1024维向量字段赋值")
    void testVectorFieldAssignment() {
        float[] embedding = new float[1024];
        for (int i = 0; i < 1024; i++) {
            embedding[i] = (float) (i * 0.001);
        }
        chunk.setEmbedding(embedding);
        assertNotNull(chunk.getEmbedding());
        assertEquals(1024, chunk.getEmbedding().length);
        assertEquals(0.0f, chunk.getEmbedding()[0]);
        assertEquals(0.001f, chunk.getEmbedding()[1], 0.0001f);
        assertEquals(1.023f, chunk.getEmbedding()[1023], 0.0001f);
    }

    @Test
    @DisplayName("sectionTitle和pageNum可空")
    void testOptionalFieldsCanBeNull() {
        chunk.setSectionTitle(null);
        chunk.setPageNum(null);
        assertNull(chunk.getSectionTitle());
        assertNull(chunk.getPageNum());
    }
}
