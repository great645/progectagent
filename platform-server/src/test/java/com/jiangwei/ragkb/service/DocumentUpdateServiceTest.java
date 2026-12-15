package com.jiangwei.ragkb.service;

import com.jiangwei.ragkb.entity.KbDocument;
import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.ragkb.repository.KbDocumentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DocumentUpdateService 单元测试。
 *
 * 测试重点：
 * 1. updateDocumentRecord 事务：版本号递增、文件替换
 * 2. replaceDocument 整体流程：事务→异步索引→删除旧文件
 * 3. forceReindex 仅递增版本不更新文件
 * 4. 异常情况
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("DocumentUpdateService 测试")
class DocumentUpdateServiceTest {

    @Mock
    private KbDocumentRepository documentRepository;
    @Mock
    private MinioStorageService minioService;
    @Mock
    private IndexService indexService;
    @Mock
    private AuditLogService auditLogService;

    @InjectMocks
    private DocumentUpdateService documentUpdateService;

    private KbDocument existingDoc;

    @BeforeEach
    void setUp() {
        existingDoc = new KbDocument();
        existingDoc.setId(1L);
        existingDoc.setKbId(10L);
        existingDoc.setFileName("old.pdf");
        existingDoc.setFileType("PDF");
        existingDoc.setFileSize(1000L);
        existingDoc.setMinioPath("kb-10/old.pdf");
        existingDoc.setVersion(1);
        existingDoc.setStatus(KbDocument.DocumentStatus.DONE);
    }

    // ==================== updateDocumentRecord 测试 ====================

    @Test
    @DisplayName("updateDocumentRecord: 正常替换并返回旧minioPath")
    void testUpdateDocumentRecord_Success() {
        when(documentRepository.findById(1L)).thenReturn(Optional.of(existingDoc));
        when(minioService.upload(any(Long.class), any())).thenReturn("kb-10/new.pdf");

        MockMultipartFile newFile = new MockMultipartFile(
                "file", "new.pdf", "application/pdf", "new".getBytes());

        String oldPath = documentUpdateService.updateDocumentRecord(10L, 1L, newFile);

        assertEquals("kb-10/old.pdf", oldPath);
        assertEquals("new.pdf", existingDoc.getFileName());
        assertEquals("kb-10/new.pdf", existingDoc.getMinioPath());
        assertEquals(2, existingDoc.getVersion());
        assertEquals(KbDocument.DocumentStatus.PENDING, existingDoc.getStatus());
        assertEquals(null, existingDoc.getErrorMsg());
        verify(documentRepository).save(existingDoc);
    }

    @Test
    @DisplayName("updateDocumentRecord: 文档不存在抛异常")
    void testUpdateDocumentRecord_NotFound() {
        when(documentRepository.findById(99L)).thenReturn(Optional.empty());
        MockMultipartFile f = new MockMultipartFile("file", "x.pdf", "application/pdf", "x".getBytes());

        assertThrows(RuntimeException.class,
                () -> documentUpdateService.updateDocumentRecord(10L, 99L, f));
        verify(minioService, never()).upload(any(Long.class), any());
    }

    @Test
    @DisplayName("updateDocumentRecord: 多次替换版本号累加")
    void testUpdateDocumentRecord_VersionIncrement() {
        existingDoc.setVersion(5);
        when(documentRepository.findById(1L)).thenReturn(Optional.of(existingDoc));
        when(minioService.upload(any(Long.class), any())).thenReturn("new-path");

        MockMultipartFile f = new MockMultipartFile(
                "file", "v2.pdf", "application/pdf", "x".getBytes());

        documentUpdateService.updateDocumentRecord(10L, 1L, f);

        assertEquals(6, existingDoc.getVersion());
    }

    // ==================== replaceDocument 测试 ====================

    @Test
    @DisplayName("replaceDocument: 完整流程 - 替换+索引+删除旧文件")
    void testReplaceDocument() {
        when(documentRepository.findById(1L)).thenReturn(Optional.of(existingDoc));
        when(minioService.upload(any(Long.class), any())).thenReturn("kb-10/new.pdf");

        MockMultipartFile newFile = new MockMultipartFile(
                "file", "new.pdf", "application/pdf", "new".getBytes());

        documentUpdateService.replaceDocument(10L, 1L, newFile);

        verify(indexService, times(1)).submitIndexTask(1L);
        verify(minioService, times(1)).delete("kb-10/old.pdf");
    }

    // ==================== forceReindex 测试 ====================

    @Test
    @DisplayName("forceReindex: 仅递增版本和重置状态，不更新文件")
    void testForceReindex() {
        existingDoc.setErrorMsg("旧错误");
        when(documentRepository.findById(1L)).thenReturn(Optional.of(existingDoc));

        documentUpdateService.forceReindex(10L, 1L);

        assertEquals(2, existingDoc.getVersion());
        assertEquals(KbDocument.DocumentStatus.PENDING, existingDoc.getStatus());
        assertEquals(null, existingDoc.getErrorMsg());
        assertEquals("old.pdf", existingDoc.getFileName());
        verify(minioService, never()).upload(any(Long.class), any());
    }

    @Test
    @DisplayName("forceReindex: 文档不存在抛异常")
    void testForceReindex_NotFound() {
        when(documentRepository.findById(99L)).thenReturn(Optional.empty());
        assertThrows(RuntimeException.class, () -> documentUpdateService.forceReindex(10L, 99L));
    }

    // ==================== forceReindexAndSubmit 测试 ====================

    @Test
    @DisplayName("forceReindexAndSubmit: 调用forceReindex后提交索引任务")
    void testForceReindexAndSubmit() {
        when(documentRepository.findById(1L)).thenReturn(Optional.of(existingDoc));

        documentUpdateService.forceReindexAndSubmit(10L, 1L);

        verify(indexService, times(1)).submitIndexTask(1L);
    }

    @Test
    @DisplayName("P0 replaceDocument: docId 不属于路径 kbId 时拒绝（跨库 IDOR）")
    void testReplaceDocument_CrossKbBlocked() {
        when(documentRepository.findById(1L)).thenReturn(Optional.of(existingDoc));
        MockMultipartFile newFile = new MockMultipartFile(
                "file", "new.pdf", "application/pdf", "new".getBytes());

        assertThrows(com.jiangwei.ragkb.exception.BizException.class,
                () -> documentUpdateService.replaceDocument(999L, 1L, newFile));
        verify(minioService, never()).upload(any(Long.class), any());
        verify(indexService, never()).submitIndexTask(any(Long.class));
    }

    @Test
    @DisplayName("P0 forceReindexAndSubmit: 已删除文档拒绝重建")
    void testForceReindexAndSubmit_DeletedBlocked() {
        existingDoc.setIsDeleted(true);
        when(documentRepository.findById(1L)).thenReturn(Optional.of(existingDoc));

        assertThrows(com.jiangwei.ragkb.exception.BizException.class,
                () -> documentUpdateService.forceReindexAndSubmit(10L, 1L));
        verify(indexService, never()).submitIndexTask(any(Long.class));
    }
}
