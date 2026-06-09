package com.jiangwei.salesAgent.security;

public class UserContext {

    private static final ThreadLocal<UserInfo> HOLDER = new ThreadLocal<>();

    public record UserInfo(Long userId, String username, String role, Long regionId, Long repId) {}

    public static void set(UserInfo info) { HOLDER.set(info); }
    public static UserInfo get() { return HOLDER.get(); }
    public static void clear() { HOLDER.remove(); }

    public static boolean isDirector() {
        UserInfo u = get();
        return u != null && "SALES_DIRECTOR".equals(u.role());
    }

    public static boolean isManager() {
        UserInfo u = get();
        return u != null && "SALES_MANAGER".equals(u.role());
    }

    /**
     * 获取当前用户的权限范围说明，用于在查询结果中附加提示。
     * 返回 null 表示无需提示（总监或无上下文）。
     */
    public static String getPermissionScopeHint() {
        UserInfo u = get();
        if (u == null || "SALES_DIRECTOR".equals(u.role())) return null;
        if ("SALES_REP".equals(u.role())) {
            return "【权限提示】您的角色为销售专员，仅可查看本人数据。如需查看更多数据，请联系管理员提权。";
        }
        if ("SALES_MANAGER".equals(u.role())) {
            return "【权限提示】您的角色为区域经理，仅可查看本大区数据。如需查看全公司数据，请联系总监。";
        }
        return "【权限提示】您的角色未识别，数据访问受限。请联系管理员。";
    }
}
