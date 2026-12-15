package com.jiangwei.platform.finance;

import cn.dev33.satoken.stp.StpUtil;

/**
 * 当前会话操作人。审批人/审计统一从这里取真实登录用户，禁止写死 finance/management 常量。
 */
public final class CurrentActor {

    public record Actor(Long userId, String username, String displayName, String role, Long regionId) {
        public Actor(Long userId, String username, String displayName, String role) {
            this(userId, username, displayName, role, null);
        }

        public String name() {
            if (displayName != null && !displayName.isBlank()) return displayName;
            if (username != null && !username.isBlank()) return username;
            return "system";
        }

        public boolean hasRole(String... roles) {
            if (roles == null) return false;
            for (String r : roles) {
                if (r != null && r.equalsIgnoreCase(role)) return true;
            }
            return false;
        }
    }

    private CurrentActor() {
    }

    public static Actor current() {
        try {
            if (StpUtil.isLogin()) {
                var session = StpUtil.getSession();
                Object uid = session.get("userId");
                Long userId = null;
                if (uid != null && !String.valueOf(uid).isBlank()) {
                    try {
                        userId = Long.valueOf(String.valueOf(uid));
                    } catch (NumberFormatException ignored) {
                    }
                }
                String username = str(session.get("username"));
                if (username == null) username = str(StpUtil.getLoginIdDefaultNull());
                Long regionId = null;
                Object rid = session.get("regionId");
                if (rid != null && !String.valueOf(rid).isBlank()) {
                    try {
                        regionId = Long.valueOf(String.valueOf(rid));
                    } catch (NumberFormatException ignored) {
                    }
                }
                return new Actor(userId, username, str(session.get("displayName")), str(session.get("role")),
                        regionId);
            }
        } catch (Exception ignored) {
            // 无请求上下文（如单元测试）时回退为系统身份
        }
        return new Actor(null, "system", "system", "SYSTEM", null);
    }

    public static String name() {
        return current().name();
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
