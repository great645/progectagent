package com.jiangwei.salesAgent.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * UserContext ThreadLocal 单元测试。
 *
 * 测试范围：
 * 1. ThreadLocal 在同一线程内的读写
 * 2. 不同线程之间的隔离
 * 3. clear() 后值恢复为 null
 * 4. isDirector() / isManager() 角色判断
 */
@DisplayName("UserContext ThreadLocal 测试")
class UserContextTest {

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("默认：未 set 时 get() 返回 null")
    void testDefaultIsNull() {
        UserContext.clear();
        assertNull(UserContext.get());
    }

    @Test
    @DisplayName("set 后能正常读取 UserInfo 字段")
    void testSetAndGet() {
        UserContext.UserInfo info = new UserContext.UserInfo(
                100L, "zhangsan", "SALES_REP", 1L, 100L);
        UserContext.set(info);

        UserContext.UserInfo result = UserContext.get();
        assertNotNull(result);
        assertEquals(100L, result.userId());
        assertEquals("zhangsan", result.username());
        assertEquals("SALES_REP", result.role());
        assertEquals(1L, result.regionId());
        assertEquals(100L, result.repId());
    }

    @Test
    @DisplayName("clear 后 ThreadLocal 恢复 null")
    void testClearResetsToNull() {
        UserContext.set(new UserContext.UserInfo(1L, "a", "SALES_REP", 1L, 1L));
        assertNotNull(UserContext.get());
        UserContext.clear();
        assertNull(UserContext.get());
    }

    @Test
    @DisplayName("isDirector: SALES_DIRECTOR 应返回 true")
    void testIsDirector_True() {
        UserContext.set(new UserContext.UserInfo(1L, "a", "SALES_DIRECTOR", null, null));
        assertTrue(UserContext.isDirector());
        assertFalse(UserContext.isManager());
    }

    @Test
    @DisplayName("isManager: SALES_MANAGER 应返回 true")
    void testIsManager_True() {
        UserContext.set(new UserContext.UserInfo(1L, "a", "SALES_MANAGER", 1L, null));
        assertTrue(UserContext.isManager());
        assertFalse(UserContext.isDirector());
    }

    @Test
    @DisplayName("isDirector / isManager: SALES_REP 都应返回 false")
    void testIsRep_False() {
        UserContext.set(new UserContext.UserInfo(1L, "a", "SALES_REP", 1L, 5L));
        assertFalse(UserContext.isDirector());
        assertFalse(UserContext.isManager());
    }

    @Test
    @DisplayName("未 set 时 isDirector / isManager 返回 false")
    void testNullIsFalse() {
        assertFalse(UserContext.isDirector());
        assertFalse(UserContext.isManager());
    }

    @Test
    @DisplayName("不同线程之间 ThreadLocal 隔离")
    void testThreadLocalIsolation() throws InterruptedException {
        UserContext.set(new UserContext.UserInfo(100L, "MAIN", "SALES_REP", 1L, 100L));

        Thread otherThread = new Thread(() -> {
            // 新线程读取 null
            assertNull(UserContext.get());
            // 设置自己线程的值
            UserContext.set(new UserContext.UserInfo(
                    200L, "OTHER", "SALES_MANAGER", 2L, 200L));
            assertEquals("OTHER", UserContext.get().username());
        });
        otherThread.start();
        otherThread.join();

        // 主线程的值不受子线程影响
        assertEquals(100L, UserContext.get().userId());
        assertEquals("MAIN", UserContext.get().username());
    }

    @Test
    @DisplayName("UserInfo record 字段相等性")
    void testUserInfoEquality() {
        UserContext.UserInfo a = new UserContext.UserInfo(1L, "x", "SALES_REP", 1L, 1L);
        UserContext.UserInfo b = new UserContext.UserInfo(1L, "x", "SALES_REP", 1L, 1L);
        UserContext.UserInfo c = new UserContext.UserInfo(1L, "x", "SALES_REP", 1L, 2L);

        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertNotEquals(a, c);
    }
}
