package com.jiangwei.ragkb.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * UserContext ThreadLocal 单元测试。
 *
 * P0 修复：默认值由 ThreadLocal.withInitial 改为 nullable + getXxx() 兜底返回最小权限值。
 * - getUserId() 未 set 时返回 0L（不再返回 1L）
 * - getRole() 未 set 时返回 "USER"（不再返回 "admin"）
 * - isAdmin() 未 set 时永远返回 false
 */
@DisplayName("UserContext ThreadLocal 测试 (P0 修复后)")
class UserContextTest {

    @AfterEach
    void tearDown() {
        // 清理避免污染其他测试
        UserContext.clear();
    }

    @Test
    @DisplayName("P0 修复：默认值 userId=0, role='USER'（不再是 1 和 'admin'）")
    void testDefaultValues_Secure() {
        UserContext.clear();
        assertEquals(0L, UserContext.getUserId());
        assertEquals("", UserContext.getDepartmentId());
        assertEquals("USER", UserContext.getRole());
        // P0 修复：默认值不再是 ADMIN，isAdmin() 必须返回 false
        assertFalse(UserContext.isAdmin(), "默认值必须为非 admin，防止未及时 set 时 isAdmin 误判");
    }

    @Test
    @DisplayName("set 后能正常读取")
    void testSetAndGet() {
        UserContext.set(100L, "TECH", "MEMBER");
        assertEquals(100L, UserContext.getUserId());
        assertEquals("TECH", UserContext.getDepartmentId());
        assertEquals("MEMBER", UserContext.getRole());
    }

    @Test
    @DisplayName("isAdmin: ADMIN 应返回 true")
    void testIsAdmin_True() {
        UserContext.set(1L, "HR", "ADMIN");
        assertTrue(UserContext.isAdmin());
    }

    /**
     * 行为变更：旧版本采用 equalsIgnoreCase，新版本采用严格 equals。
     * 演示项目统一使用 "ADMIN" 大写，不再做大小写兼容。
     */
    @Test
    @DisplayName("isAdmin: 大小写敏感：admin（首字母大写）应返回 false")
    void testIsAdmin_CaseSensitive() {
        UserContext.set(1L, "HR", "admin");
        assertFalse(UserContext.isAdmin());
    }

    @Test
    @DisplayName("isAdmin: 大小写敏感：Admin 应返回 false")
    void testIsAdmin_CaseSensitive2() {
        UserContext.set(1L, "HR", "Admin");
        assertFalse(UserContext.isAdmin());
    }

    @Test
    @DisplayName("isAdmin: MEMBER 应返回 false")
    void testIsAdmin_False() {
        UserContext.set(1L, "HR", "MEMBER");
        assertFalse(UserContext.isAdmin());
    }

    @Test
    @DisplayName("isAdmin: 空字符串应返回 false")
    void testIsAdmin_Empty() {
        UserContext.set(1L, "HR", "");
        assertFalse(UserContext.isAdmin());
    }

    @Test
    @DisplayName("P0 修复：clear 后所有值恢复为安全默认值")
    void testClearResetsToDefault() {
        UserContext.set(100L, "TECH", "MEMBER");
        assertEquals(100L, UserContext.getUserId());
        UserContext.clear();
        // P0 修复：clear 后为安全默认值
        assertEquals(0L, UserContext.getUserId());
        assertEquals("", UserContext.getDepartmentId());
        assertEquals("USER", UserContext.getRole());
        assertFalse(UserContext.isAdmin());
    }

    @Test
    @DisplayName("不同线程之间 ThreadLocal 隔离")
    void testThreadLocalIsolation() throws InterruptedException {
        UserContext.set(100L, "MAIN_THREAD", "MEMBER");

        Thread otherThread = new Thread(() -> {
            // 新线程：getXxx() 返回安全默认值
            assertEquals(0L, UserContext.getUserId());
            assertEquals("", UserContext.getDepartmentId());
            assertEquals("USER", UserContext.getRole());
            assertFalse(UserContext.isAdmin());
            // 设置自己线程的值
            UserContext.set(200L, "OTHER_THREAD", "ADMIN");
            assertEquals(200L, UserContext.getUserId());
            assertTrue(UserContext.isAdmin());
        });
        otherThread.start();
        otherThread.join();

        // 主线程的值不受子线程影响
        assertEquals(100L, UserContext.getUserId());
        assertEquals("MAIN_THREAD", UserContext.getDepartmentId());
        assertEquals("MEMBER", UserContext.getRole());
    }

    @Test
    @DisplayName("可以连续多次 set 覆盖")
    void testMultipleSets() {
        UserContext.set(1L, "HR", "MEMBER");
        UserContext.set(2L, "TECH", "ADMIN");
        UserContext.set(3L, "PROD", "MEMBER");
        assertEquals(3L, UserContext.getUserId());
        assertEquals("PROD", UserContext.getDepartmentId());
        assertEquals("MEMBER", UserContext.getRole());
    }
}
