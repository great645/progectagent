package com.jiangwei.ragkb.security;

/**
 * RAG 端用户上下文（ThreadLocal）。
 * <p>
 * 默认值已修复为"最小权限"：未登录 / 未及时写入时，所有 getter 返回最小权限值，
 * 避免下游 `isAdmin()` 错误返回 true 导致的越权。
 * <ul>
 *   <li>USER_ID 默认 0L（0 表示未登录）</li>
 *   <li>DEPARTMENT_ID 默认空串（非 "ALL"）</li>
 *   <li>ROLE 默认 "USER"（不是 "ADMIN"）</li>
 * </ul>
 */
public class UserContext {

    private static final ThreadLocal<Long> USER_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> DEPARTMENT_ID = new ThreadLocal<>();
    private static final ThreadLocal<String> ROLE = new ThreadLocal<>();

    public static Long getUserId() {
        Long v = USER_ID.get();
        return v == null ? 0L : v;
    }

    public static String getDepartmentId() {
        String v = DEPARTMENT_ID.get();
        return v == null ? "" : v;
    }

    public static String getRole() {
        String v = ROLE.get();
        return v == null ? "USER" : v;
    }

    /**
     * 是否管理员——修复后：默认值 "USER"，未登录时永远返回 false。
     * 仅当显式写入 "ADMIN" 才返回 true。
     */
    public static boolean isAdmin() {
        return "ADMIN".equals(ROLE.get());
    }

    public static void set(Long userId, String departmentId, String role) {
        USER_ID.set(userId);
        DEPARTMENT_ID.set(departmentId);
        ROLE.set(role);
    }

    public static void clear() {
        USER_ID.remove();
        DEPARTMENT_ID.remove();
        ROLE.remove();
    }
}
