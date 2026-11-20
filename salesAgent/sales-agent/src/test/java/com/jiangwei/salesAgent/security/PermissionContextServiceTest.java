package com.jiangwei.salesAgent.security;

import com.jiangwei.salesAgent.entity.SalesRep;
import com.jiangwei.salesAgent.repository.SalesRepRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

/**
 * 权限上下文服务测试：验证工具线程身份恢复与会话隔离。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("PermissionContextService 测试")
class PermissionContextServiceTest {

    @Mock
    private SalesRepRepository repRepository;

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    private SalesRep rep(Long id, String role, Long regionId) {
        SalesRep rep = new SalesRep();
        rep.setId(id);
        rep.setName("用户" + id);
        rep.setUsername("user" + id);
        rep.setRole(role);
        rep.setRegionId(regionId);
        return rep;
    }

    @Test
    @DisplayName("resolve: 从 u{userId}:sessionId 恢复正确的销售专员上下文")
    void testResolve_Rep() {
        when(repRepository.findById(2L)).thenReturn(Optional.of(rep(2L, "SALES_REP", 1L)));
        PermissionContextService service = new PermissionContextService(repRepository);

        UserContext.UserInfo info = service.resolve("u2:session-001");

        assertEquals(2L, info.userId());
        assertEquals("SALES_REP", info.role());
        assertEquals(1L, info.regionId());
        assertEquals(2L, info.repId(), "专员必须绑定自己的 repId");
    }

    @Test
    @DisplayName("resolve: 经理不绑定 repId")
    void testResolve_Manager() {
        when(repRepository.findById(7L)).thenReturn(Optional.of(rep(7L, "SALES_MANAGER", 3L)));
        PermissionContextService service = new PermissionContextService(repRepository);

        UserContext.UserInfo info = service.resolve("u7:session-001");

        assertEquals("SALES_MANAGER", info.role());
        assertEquals(3L, info.regionId());
        assertNull(info.repId());
    }

    @Test
    @DisplayName("resolve: 非法或伪造的会话 ID 一律拒绝")
    void testResolve_InvalidMemoryId() {
        PermissionContextService service = new PermissionContextService(repRepository);

        assertThrows(SecurityException.class, () -> service.resolve(null));
        assertThrows(SecurityException.class, () -> service.resolve("session-001"));
        assertThrows(SecurityException.class, () -> service.resolve("u:session"));
        assertThrows(SecurityException.class, () -> service.resolve("uabc:session"));
        assertThrows(SecurityException.class, () -> service.resolve("u999:session"));
    }

    @Test
    @DisplayName("resolve: 未知角色或无大区用户拒绝")
    void testResolve_InvalidUser() {
        when(repRepository.findById(9L)).thenReturn(Optional.of(rep(9L, "ADMIN", 1L)));
        when(repRepository.findById(10L)).thenReturn(Optional.of(rep(10L, "SALES_REP", null)));
        PermissionContextService service = new PermissionContextService(repRepository);

        assertThrows(SecurityException.class, () -> service.resolve("u9:session"));
        assertThrows(SecurityException.class, () -> service.resolve("u10:session"));
    }

    @Test
    @DisplayName("execute: 执行期间设置上下文，结束后清理")
    void testExecute_CleansUp() {
        when(repRepository.findById(2L)).thenReturn(Optional.of(rep(2L, "SALES_REP", 1L)));
        PermissionContextService service = new PermissionContextService(repRepository);

        String result = service.execute("u2:session", () -> {
            assertEquals(2L, UserContext.get().userId());
            return "ok";
        });

        assertEquals("ok", result);
        assertNull(UserContext.get());
    }

    @Test
    @DisplayName("scopedMemoryId: 会话 ID 必须带当前用户前缀")
    void testScopedMemoryId() {
        PermissionContextService service = new PermissionContextService(repRepository);
        UserContext.UserInfo info = new UserContext.UserInfo(2L, "u", "SALES_REP", 1L, 2L);

        assertEquals("u2:session-001", service.scopedMemoryId(info, "session-001"));
        assertThrows(SecurityException.class, () -> service.scopedMemoryId(null, "session-001"));
    }
}
