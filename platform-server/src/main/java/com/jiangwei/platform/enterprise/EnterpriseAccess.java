package com.jiangwei.platform.enterprise;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.ragkb.exception.BizException;

/**
 * 企业模块的轻量角色校验。管理员默认拥有全部模块权限。
 */
public final class EnterpriseAccess {

    private EnterpriseAccess() {
    }

    public static String currentRole() {
        Object role = StpUtil.getSession().get("role");
        return role == null ? "" : role.toString();
    }

    public static void requireLogin() {
        StpUtil.checkLogin();
    }

    public static void requireAny(String... allowedRoles) {
        StpUtil.checkLogin();
        String role = currentRole();
        if ("ADMIN".equals(role)) return;
        for (String allowed : allowedRoles) {
            if (allowed.equals(role)) return;
        }
        throw BizException.forbidden("当前角色无权访问该模块");
    }

    public static boolean isSalesRole() {
        return currentRole().startsWith("SALES_");
    }
}
