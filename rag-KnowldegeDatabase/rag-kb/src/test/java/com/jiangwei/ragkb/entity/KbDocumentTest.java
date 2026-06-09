package com.jiangwei.ragkb.entity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * KbDocument 实体单元测试。
 *
 * 测试范围：
 * 1. 字段默认值
 * 2. DocumentStatus 枚举
 * 3. 业务字段约束（kbId、fileName、minioPath、uploadedBy等非空）
 * 4. 版本号管理
 */
@DisplayName("KbDocument 实体测试")
class KbDocumentTest {

    private KbDocument doc;

    @BeforeEach
    void setUp() {
        doc = new KbDocument();
    }

    // ==================== 默认值测试 ====================

    @Test
    @DisplayName("新建文档默认状态为PENDING")
    void testNewDocStatusShouldBePending() {
        assertEquals(KbDocument.DocumentStatus.PENDING, doc.getStatus());
    }

    @Test
    @DisplayName("新建文档默认版本号为1")
    void testNewDocVersionShouldBeOne() {
        assertEquals(1, doc.getVersion());
    }

    @Test
    @DisplayName("新建文档默认分块数为0")
    void testNewDocChunkCountShouldBeZero() {
        assertEquals(0, doc.getChunkCount());
    }

    @Test
    @DisplayName("新建文档默认Token数为0")
    void testNewDocTokenCountShouldBeZero() {
        assertEquals(0, doc.getTokenCount());
    }

    @Test
    @DisplayName("新建文档默认未删除")
    void testNewDocIsDeletedShouldBeFalse() {
        assertEquals(false, doc.getIsDeleted());
    }

    @Test
    @DisplayName("新建文档errorMsg为null")
    void testNewDocErrorMsgShouldBeNull() {
        assertNull(doc.getErrorMsg());
    }

    @Test
    @DisplayName("新建文档indexedAt为null")
    void testNewDocIndexedAtShouldBeNull() {
        assertNull(doc.getIndexedAt());
    }

    // ==================== 字段赋值测试 ====================

    @Test
    @DisplayName("可以正常赋值所有字段")
    void testAllFieldsAssignment() {
        LocalDateTime now = LocalDateTime.now();
        doc.setId(1L);
        doc.setKbId(10L);
        doc.setFileName("测试文档.pdf");
        doc.setFileType("PDF");
        doc.setFileSize(1024L);
        doc.setMinioPath("kb-10/2026/05/test.pdf");
        doc.setStatus(KbDocument.DocumentStatus.DONE);
        doc.setErrorMsg(null);
        doc.setChunkCount(15);
        doc.setTokenCount(8000);
        doc.setVersion(3);
        doc.setUploadedBy(100L);
        doc.setUploadedAt(now);
        doc.setIndexedAt(now.plusMinutes(5));
        doc.setIsDeleted(false);

        assertEquals(1L, doc.getId());
        assertEquals(10L, doc.getKbId());
        assertEquals("测试文档.pdf", doc.getFileName());
        assertEquals("PDF", doc.getFileType());
        assertEquals(1024L, doc.getFileSize());
        assertEquals("kb-10/2026/05/test.pdf", doc.getMinioPath());
        assertEquals(KbDocument.DocumentStatus.DONE, doc.getStatus());
        assertEquals(15, doc.getChunkCount());
        assertEquals(8000, doc.getTokenCount());
        assertEquals(3, doc.getVersion());
        assertEquals(100L, doc.getUploadedBy());
        assertNotNull(doc.getIndexedAt());
        assertEquals(false, doc.getIsDeleted());
    }

    // ==================== DocumentStatus 枚举测试 ====================

    @Test
    @DisplayName("DocumentStatus 枚举应包含4个值")
    void testDocumentStatusEnumValues() {
        KbDocument.DocumentStatus[] values = KbDocument.DocumentStatus.values();
        assertEquals(4, values.length);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "PROCESSING", "DONE", "FAILED"})
    @DisplayName("DocumentStatus 枚举值合法性")
    void testDocumentStatusValueOf(String name) {
        assertNotNull(KbDocument.DocumentStatus.valueOf(name));
    }

    @Test
    @DisplayName("状态流转: PENDING → PROCESSING → DONE")
    void testStatusFlow() {
        doc.setStatus(KbDocument.DocumentStatus.PENDING);
        assertEquals(KbDocument.DocumentStatus.PENDING, doc.getStatus());
        doc.setStatus(KbDocument.DocumentStatus.PROCESSING);
        assertEquals(KbDocument.DocumentStatus.PROCESSING, doc.getStatus());
        doc.setStatus(KbDocument.DocumentStatus.DONE);
        assertEquals(KbDocument.DocumentStatus.DONE, doc.getStatus());
    }

    @Test
    @DisplayName("状态流转: PENDING → PROCESSING → FAILED")
    void testStatusFlowFailure() {
        doc.setStatus(KbDocument.DocumentStatus.PENDING);
        doc.setStatus(KbDocument.DocumentStatus.PROCESSING);
        doc.setStatus(KbDocument.DocumentStatus.FAILED);
        doc.setErrorMsg("Embedding API超时");
        assertEquals(KbDocument.DocumentStatus.FAILED, doc.getStatus());
        assertEquals("Embedding API超时", doc.getErrorMsg());
    }

    // ==================== 版本号测试 ====================

    @Test
    @DisplayName("重建索引时版本号递增")
    void testVersionIncrement() {
        assertEquals(1, doc.getVersion());
        doc.setVersion(doc.getVersion() + 1);
        assertEquals(2, doc.getVersion());
        doc.setVersion(doc.getVersion() + 1);
        assertEquals(3, doc.getVersion());
    }

    // ==================== 软删除测试 ====================

    @Test
    @DisplayName("软删除标记 is_deleted 设置为true")
    void testSoftDelete() {
        assertFalse(doc.getIsDeleted());
        doc.setIsDeleted(true);
        assertTrue(doc.getIsDeleted());
    }
}
