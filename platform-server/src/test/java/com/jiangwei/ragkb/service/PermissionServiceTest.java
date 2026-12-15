package com.jiangwei.ragkb.service;

import com.jiangwei.ragkb.entity.KnowledgeBase;
import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.ragkb.exception.BizException;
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

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * PermissionService 权限校验单元测试。
 *
 * 测试重点：
 * 1. 管理员直接放行
 * 2. 公开知识库直接放行
 * 3. 用户/部门权限匹配
 * 4. 无权限抛出 BizException
 * 5. requireRead vs requireWrite 的区别
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("PermissionService 测试")
class PermissionServiceTest {

    @Mock
    private KbPermissionRepository permissionRepository;

    @Mock
    private KnowledgeBaseRepository kbRepository;
    @Mock
    private AuditLogService auditLogService;

    @InjectMocks
    private PermissionService permissionService;

    @BeforeEach
    void setUp() {
        // 默认非管理员
        UserContext.set(100L, "TECH", "MEMBER");
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    // ==================== requireRead 测试 ====================

    @Test
    @DisplayName("requireRead: 管理员直接放行，无需查询权限")
    void testRequireRead_AdminBypass() {
        UserContext.set(1L, "ALL", "ADMIN");
        assertDoesNotThrow(() -> permissionService.requireRead(1L));
        // 管理员路径不应查询权限repository
        verify(permissionRepository, never()).existsByKbIdAndSubjectTypeAndSubjectId(
                any(), anyString(), anyString());
    }

    @Test
    @DisplayName("requireRead: 公开知识库直接放行")
    void testRequireRead_PublicKb() {
        KnowledgeBase publicKb = new KnowledgeBase();
        publicKb.setId(1L);
        publicKb.setIsPublic(true);
        when(kbRepository.findById(1L)).thenReturn(Optional.of(publicKb));

        assertDoesNotThrow(() -> permissionService.requireRead(1L));
        verify(kbRepository).findById(1L);
    }

    @Test
    @DisplayName("requireRead: 知识库不存在时按非公开处理且无权限，抛异常")
    void testRequireRead_KbNotFound_NotPublic_NoPermission() {
        when(kbRepository.findById(99L)).thenReturn(Optional.empty());
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(
                eq(99L), eq("USER"), anyString())).thenReturn(false);
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(
                eq(99L), eq("DEPARTMENT"), anyString())).thenReturn(false);

        BizException ex = assertThrows(BizException.class,
                () -> permissionService.requireRead(99L));
        assertEquals(403, ex.getCode());
        assertEquals("无权访问该知识库", ex.getMessage());
    }

    @Test
    @DisplayName("requireRead: 非公开知识库，用户有USER权限时放行")
    void testRequireRead_UserPermission() {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(1L);
        kb.setIsPublic(false);
        when(kbRepository.findById(1L)).thenReturn(Optional.of(kb));
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(
                1L, "USER", "100")).thenReturn(true);

        assertDoesNotThrow(() -> permissionService.requireRead(1L));
    }

    @Test
    @DisplayName("requireRead: 非公开知识库，部门有DEPARTMENT权限时放行")
    void testRequireRead_DepartmentPermission() {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(1L);
        kb.setIsPublic(false);
        when(kbRepository.findById(1L)).thenReturn(Optional.of(kb));
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(
                1L, "USER", "100")).thenReturn(false);
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(
                1L, "DEPARTMENT", "TECH")).thenReturn(true);

        assertDoesNotThrow(() -> permissionService.requireRead(1L));
    }

    @Test
    @DisplayName("requireRead: 用户和部门都没有权限，抛403")
    void testRequireRead_NoPermission() {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(1L);
        kb.setIsPublic(false);
        when(kbRepository.findById(1L)).thenReturn(Optional.of(kb));
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(
                any(Long.class), anyString(), anyString())).thenReturn(false);

        BizException ex = assertThrows(BizException.class,
                () -> permissionService.requireRead(1L));
        assertEquals(403, ex.getCode());
    }

    // ==================== requireWrite 测试 ====================

    @Test
    @DisplayName("requireWrite: 管理员直接放行")
    void testRequireWrite_AdminBypass() {
        UserContext.set(1L, "ALL", "ADMIN");
        assertDoesNotThrow(() -> permissionService.requireWrite(1L));
        verify(permissionRepository, never())
                .existsByKbIdAndSubjectTypeAndSubjectIdAndPermissionIn(
                        any(), anyString(), anyString(), anyList());
    }

    @Test
    @DisplayName("requireWrite: 用户有WRITE权限放行")
    void testRequireWrite_UserWritePermission() {
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectIdAndPermissionIn(
                1L, "USER", "100", List.of("WRITE", "ADMIN"))).thenReturn(true);

        assertDoesNotThrow(() -> permissionService.requireWrite(1L));
    }

    @Test
    @DisplayName("requireWrite: 用户有ADMIN权限放行")
    void testRequireWrite_UserAdminPermission() {
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectIdAndPermissionIn(
                1L, "USER", "100", List.of("WRITE", "ADMIN"))).thenReturn(true);

        assertDoesNotThrow(() -> permissionService.requireWrite(1L));
    }

    @Test
    @DisplayName("requireWrite: 部门有WRITE权限放行")
    void testRequireWrite_DepartmentWritePermission() {
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectIdAndPermissionIn(
                1L, "USER", "100", List.of("WRITE", "ADMIN"))).thenReturn(false);
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectIdAndPermissionIn(
                1L, "DEPARTMENT", "TECH", List.of("WRITE", "ADMIN"))).thenReturn(true);

        assertDoesNotThrow(() -> permissionService.requireWrite(1L));
    }

    @Test
    @DisplayName("requireWrite: 只有READ权限时拒绝")
    void testRequireWrite_OnlyReadPermission() {
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectIdAndPermissionIn(
                any(Long.class), anyString(), anyString(), anyList())).thenReturn(false);

        BizException ex = assertThrows(BizException.class,
                () -> permissionService.requireWrite(1L));
        assertEquals(403, ex.getCode());
        assertEquals("无文档管理权限", ex.getMessage());
    }

    @Test
    @DisplayName("requireWrite: 公开知识库但无WRITE权限时仍拒绝（写不继承公开）")
    void testRequireWrite_PublicKbButNoWrite() {
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectIdAndPermissionIn(
                any(Long.class), anyString(), anyString(), anyList())).thenReturn(false);

        assertThrows(BizException.class, () -> permissionService.requireWrite(1L));
    }
}
