package com.jiangwei.platform.finance;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * 财务域角色校验：财务节点仅 FINANCE/ADMIN，管理层节点仅 MANAGEMENT/ADMIN。
 */
public final class FinanceRoles {

    private FinanceRoles() {
    }

    public static String role() {
        return CurrentActor.current().role() == null ? "" : CurrentActor.current().role();
    }

    public static boolean has(String... roles) {
        String r = role();
        for (String x : roles) {
            if (x != null && x.equalsIgnoreCase(r)) return true;
        }
        return false;
    }

    public static void require(String message, String... roles) {
        if (!has(roles)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, message);
        }
    }
}
