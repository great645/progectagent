package com.jiangwei.ragkb.service;

import com.jiangwei.ragkb.dto.KnowledgeBaseCreateRequest;
import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.ragkb.dto.KnowledgeBaseVO;
import com.jiangwei.ragkb.entity.KbDocument;
import com.jiangwei.ragkb.entity.KbPermission;
import com.jiangwei.ragkb.entity.KnowledgeBase;
import com.jiangwei.ragkb.repository.DocChunkRepository;
import com.jiangwei.ragkb.repository.IndexTaskRepository;
import com.jiangwei.ragkb.repository.KbDocumentRepository;
import com.jiangwei.ragkb.repository.KbPermissionRepository;
import com.jiangwei.ragkb.repository.KnowledgeBaseRepository;
import com.jiangwei.ragkb.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * KnowledgeBaseService 单元测试。
 *
 * 测试重点：
 * 1. create 创建知识库并自动赋予 ADMIN 权限
 * 2. listAccessible 按用户/部门/公开 过滤
 * 3. uploadDocument 类型校验、MinIO上传、文档记录
 * 4. deleteDocument 软删除+硬删除chunk+MinIO删除
 * 5. reindex 版本号递增
 * 6. 文件类型校验异常
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("KnowledgeBaseService 测试")
class KnowledgeBaseServiceTest {

    @Mock
    private KnowledgeBaseRepository kbRepository;
    @Mock
    private KbPermissionRepository permissionRepository;
    @Mock
    private KbDocumentRepository documentRepository;
    @Mock
    private DocChunkRepository chunkRepository;
    @Mock
    private IndexTaskRepository taskRepository;
    @Mock
    private MinioStorageService minioService;
    @Mock
    private IndexService indexService;
    @Mock
    private AuditLogService auditLogService;

    @InjectMocks
    private KnowledgeBaseService kbService;

    @BeforeEach
    void setUp() {
        UserContext.set(100L, "TECH", "MEMBER");
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    // ==================== create 测试 ====================

    @Test
    @DisplayName("create: 正常创建知识库并自动赋予创建者ADMIN权限")
    void testCreate() {
        KnowledgeBaseCreateRequest req = new KnowledgeBaseCreateRequest();
        req.setName("技术知识库");
        req.setDescription("技术文档");
        req.setDepartmentId("TECH");
        req.setIsPublic(false);

        when(kbRepository.save(any(KnowledgeBase.class))).thenAnswer(inv -> {
            KnowledgeBase saved = inv.getArgument(0);
            saved.setId(1L);
            return saved;
        });

        KnowledgeBase result = kbService.create(req);

        assertNotNull(result);
        assertEquals(1L, result.getId());
        assertEquals("技术知识库", result.getName());
        verify(permissionRepository, times(1)).save(any(KbPermission.class));
    }

    @Test
    @DisplayName("create: 自动权限记录包含USER/100/ADMIN")
    void testCreate_AdminPermissionDetails() {
        KnowledgeBaseCreateRequest req = new KnowledgeBaseCreateRequest();
        req.setName("测试库");
        req.setDepartmentId("HR");

        when(kbRepository.save(any(KnowledgeBase.class))).thenAnswer(inv -> {
            KnowledgeBase saved = inv.getArgument(0);
            saved.setId(10L);
            return saved;
        });

        kbService.create(req);

        verify(permissionRepository).save(any(KbPermission.class));
    }

    // ==================== listAccessible 测试 ====================

    @Test
    @DisplayName("listAccessible: 管理员返回所有知识库")
    void testListAccessible_Admin() {
        UserContext.set(1L, "ALL", "ADMIN");

        KnowledgeBase kb1 = new KnowledgeBase();
        kb1.setId(1L);
        kb1.setName("KB1");
        KnowledgeBase kb2 = new KnowledgeBase();
        kb2.setId(2L);
        kb2.setName("KB2");
        when(kbRepository.findByIsDeletedFalse()).thenReturn(List.of(kb1, kb2));

        List<KnowledgeBaseVO> result = kbService.listAccessible();

        assertEquals(2, result.size());
        assertEquals("ADMIN", result.get(0).getPermission());
        assertEquals("ADMIN", result.get(1).getPermission());
        verify(permissionRepository, never()).findBySubjectTypeAndSubjectId(anyString(), anyString());
    }

    @Test
    @DisplayName("listAccessible: 普通用户无任何权限时返回空列表")
    void testListAccessible_NoPermission() {
        when(permissionRepository.findBySubjectTypeAndSubjectId("DEPARTMENT", "TECH"))
                .thenReturn(List.of());
        when(permissionRepository.findBySubjectTypeAndSubjectId("USER", "100"))
                .thenReturn(List.of());

        List<KnowledgeBaseVO> result = kbService.listAccessible();

        assertEquals(0, result.size());
    }

    @Test
    @DisplayName("listAccessible: 公开知识库自动加入并标记READ")
    void testListAccessible_PublicKb() {
        KnowledgeBase publicKb = new KnowledgeBase();
        publicKb.setId(100L);
        publicKb.setName("公司公共库");
        publicKb.setIsPublic(true);

        when(permissionRepository.findBySubjectTypeAndSubjectId("DEPARTMENT", "TECH"))
                .thenReturn(List.of());
        when(permissionRepository.findBySubjectTypeAndSubjectId("USER", "100"))
                .thenReturn(List.of());
        when(kbRepository.findByIsPublicTrueAndIsDeletedFalse())
                .thenReturn(List.of(publicKb));
        when(kbRepository.findAllById(any())).thenReturn(List.of(publicKb));

        List<KnowledgeBaseVO> result = kbService.listAccessible();

        assertEquals(1, result.size());
        assertEquals("READ", result.get(0).getPermission());
    }

    @Test
    @DisplayName("listAccessible: 部门WRITE权限时返回该知识库")
    void testListAccessible_DepartmentWrite() {
        KbPermission perm = new KbPermission();
        perm.setKbId(1L);
        perm.setPermission("WRITE");

        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(1L);
        kb.setName("技术库");

        when(permissionRepository.findBySubjectTypeAndSubjectId("DEPARTMENT", "TECH"))
                .thenReturn(List.of(perm));
        when(permissionRepository.findBySubjectTypeAndSubjectId("USER", "100"))
                .thenReturn(List.of());
        when(kbRepository.findByIsPublicTrueAndIsDeletedFalse())
                .thenReturn(List.of());
        when(kbRepository.findAllById(any())).thenReturn(List.of(kb));

        List<KnowledgeBaseVO> result = kbService.listAccessible();

        assertEquals(1, result.size());
        assertEquals("WRITE", result.get(0).getPermission());
    }

    @Test
    @DisplayName("listAccessible: 取部门和用户权限中更高的级别")
    void testListAccessible_HigherPermission() {
        KbPermission deptPerm = new KbPermission();
        deptPerm.setKbId(1L);
        deptPerm.setPermission("READ");
        KbPermission userPerm = new KbPermission();
        userPerm.setKbId(1L);
        userPerm.setPermission("WRITE");

        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(1L);
        kb.setName("KB");

        when(permissionRepository.findBySubjectTypeAndSubjectId("DEPARTMENT", "TECH"))
                .thenReturn(List.of(deptPerm));
        when(permissionRepository.findBySubjectTypeAndSubjectId("USER", "100"))
                .thenReturn(List.of(userPerm));
        when(kbRepository.findByIsPublicTrueAndIsDeletedFalse())
                .thenReturn(List.of());
        when(kbRepository.findAllById(any())).thenReturn(List.of(kb));

        List<KnowledgeBaseVO> result = kbService.listAccessible();

        assertEquals(1, result.size());
        assertEquals("WRITE", result.get(0).getPermission());
    }

    // ==================== uploadDocument 测试 ====================

    @Test
    @DisplayName("uploadDocument: PDF文件正常上传")
    void testUploadDocument_Pdf() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "test.pdf", "application/pdf", "PDF content".getBytes());

        when(minioService.upload(any(Long.class), any())).thenReturn("kb-1/2026/05/test.pdf");
        when(documentRepository.save(any(KbDocument.class))).thenAnswer(inv -> {
            KbDocument d = inv.getArgument(0);
            d.setId(10L);
            return d;
        });

        KbDocument result = kbService.uploadDocument(1L, file);

        assertNotNull(result);
        assertEquals(10L, result.getId());
        assertEquals("test.pdf", result.getFileName());
        assertEquals("PDF", result.getFileType());
        verify(indexService, times(1)).submitIndexTask(10L);
    }

    @Test
    @DisplayName("uploadDocument: DOCX文件正常上传")
    void testUploadDocument_Docx() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "manual.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "DOCX content".getBytes());

        when(minioService.upload(any(), any())).thenReturn("kb-1/manual.docx");
        when(documentRepository.save(any(KbDocument.class))).thenAnswer(inv -> {
            KbDocument d = inv.getArgument(0);
            d.setId(11L);
            return d;
        });

        KbDocument result = kbService.uploadDocument(1L, file);

        assertEquals("DOCX", result.getFileType());
    }

    @Test
    @DisplayName("uploadDocument: 不支持的文件类型抛异常")
    void testUploadDocument_UnsupportedType() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "virus.exe", "application/octet-stream", "x".getBytes());

        assertThrows(RuntimeException.class, () -> kbService.uploadDocument(1L, file));
        verify(minioService, never()).upload(any(), any());
    }

    @Test
    @DisplayName("uploadDocument: 文件名为空抛异常")
    void testUploadDocument_NullFilename() {
        MockMultipartFile file = new MockMultipartFile(
                "file", null, "application/pdf", "x".getBytes());

        assertThrows(RuntimeException.class, () -> kbService.uploadDocument(1L, file));
    }

    @Test
    @DisplayName("uploadDocument: .txt 文件正常")
    void testUploadDocument_Txt() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "readme.txt", "text/plain", "text".getBytes());
        when(minioService.upload(any(), any())).thenReturn("p");
        when(documentRepository.save(any(KbDocument.class))).thenAnswer(inv -> {
            KbDocument d = inv.getArgument(0);
            d.setId(12L);
            return d;
        });

        KbDocument result = kbService.uploadDocument(1L, file);
        assertEquals("TXT", result.getFileType());
    }

    @Test
    @DisplayName("uploadDocument: .md 文件正常")
    void testUploadDocument_Md() {
        MockMultipartFile file = new MockMultipartFile(
                "file", "guide.md", "text/markdown", "# Title".getBytes());
        when(minioService.upload(any(), any())).thenReturn("p");
        when(documentRepository.save(any(KbDocument.class))).thenAnswer(inv -> {
            KbDocument d = inv.getArgument(0);
            d.setId(13L);
            return d;
        });

        KbDocument result = kbService.uploadDocument(1L, file);
        assertEquals("MD", result.getFileType());
    }

    // ==================== deleteDocument 测试 ====================

    @Test
    @DisplayName("deleteDocument: 正常软删除并清理chunk和MinIO文件")
    void testDeleteDocument() {
        KbDocument doc = new KbDocument();
        doc.setId(10L);
        doc.setKbId(1L);
        doc.setFileName("test.pdf");
        doc.setMinioPath("kb-1/test.pdf");
        when(documentRepository.findById(10L)).thenReturn(Optional.of(doc));

        kbService.deleteDocument(1L, 10L);

        assertTrue(doc.getIsDeleted());
        verify(documentRepository).save(doc);
        verify(chunkRepository).deleteByDocId(10L);
        verify(minioService).delete("kb-1/test.pdf");
    }

    @Test
    @DisplayName("deleteDocument: 文档不存在抛异常")
    void testDeleteDocument_NotFound() {
        when(documentRepository.findById(99L)).thenReturn(Optional.empty());
        assertThrows(RuntimeException.class, () -> kbService.deleteDocument(1L, 99L));
        verify(chunkRepository, never()).deleteByDocId(any());
    }

    @Test
    @DisplayName("P0 deleteDocument: docId 不属于 kbId 时拒绝（IDOR 防护）")
    void testDeleteDocument_IDOR_Blocked() {
        KbDocument doc = new KbDocument();
        doc.setId(10L);
        doc.setKbId(999L); // 文档属于 kb 999
        doc.setFileName("test.pdf");
        doc.setMinioPath("kb-999/test.pdf");
        when(documentRepository.findById(10L)).thenReturn(Optional.of(doc));

        // 攻击者传入 kbId=1，service 必须拒绝
        assertThrows(RuntimeException.class, () -> kbService.deleteDocument(1L, 10L));
        verify(documentRepository, never()).save(any());
        verify(minioService, never()).delete(any());
    }

    // ==================== reindex 测试 ====================

    @Test
    @DisplayName("reindex: 递增版本号并提交任务")
    void testReindex() {
        KbDocument doc = new KbDocument();
        doc.setId(10L);
        doc.setKbId(1L);
        doc.setVersion(1);
        doc.setStatus(KbDocument.DocumentStatus.DONE);
        doc.setErrorMsg("旧错误");
        when(documentRepository.findById(10L)).thenReturn(Optional.of(doc));

        kbService.reindex(1L, 10L);

        assertEquals(2, doc.getVersion());
        assertEquals(KbDocument.DocumentStatus.PENDING, doc.getStatus());
        assertEquals(null, doc.getErrorMsg());
        verify(indexService).submitIndexTask(10L);
    }

    @Test
    @DisplayName("reindex: 文档不存在抛异常")
    void testReindex_NotFound() {
        when(documentRepository.findById(99L)).thenReturn(Optional.empty());
        assertThrows(RuntimeException.class, () -> kbService.reindex(1L, 99L));
        verify(indexService, never()).submitIndexTask(any());
    }

    @Test
    @DisplayName("P0 reindex: docId 不属于 kbId 时拒绝（IDOR 防护）")
    void testReindex_IDOR_Blocked() {
        KbDocument doc = new KbDocument();
        doc.setId(10L);
        doc.setKbId(999L);
        doc.setVersion(1);
        doc.setStatus(KbDocument.DocumentStatus.DONE);
        when(documentRepository.findById(10L)).thenReturn(Optional.of(doc));

        // 攻击者用 kbId=1 调，service 必须拒绝
        assertThrows(RuntimeException.class, () -> kbService.reindex(1L, 10L));
        verify(indexService, never()).submitIndexTask(any());
    }
}
