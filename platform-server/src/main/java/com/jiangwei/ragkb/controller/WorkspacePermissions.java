package com.jiangwei.ragkb.controller;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 页面可达范围。具体记录、业务动作和当期审批节点仍由各领域服务独立校验。 */
final class WorkspacePermissions {
    private WorkspacePermissions() {}

    static Map<String, Object> forRole(String role) {
        boolean admin = "ADMIN".equals(role);
        boolean management = "MANAGEMENT".equals(role);
        boolean global = admin || management;
        boolean sales = Set.of("SALES_REP", "SALES_MANAGER", "SALES_DIRECTOR").contains(role);
        boolean manager = Set.of("SALES_MANAGER", "SALES_DIRECTOR").contains(role);
        boolean finance = "FINANCE".equals(role);
        boolean hr = "HR".equals(role);
        boolean dept = "DEPT_MANAGER".equals(role);
        boolean supply = "SUPPLY_CHAIN".equals(role);
        boolean member = "MEMBER".equals(role);
        var pages = new ArrayList<String>();
        if (global || finance || sales || hr || dept || supply || member) {
            pages.addAll(List.of("/oa", "/org", "/chat"));
        }
        if (global || finance || hr || dept || manager) pages.add("/approval-center");
        if (global || finance) pages.addAll(List.of("/finance", "/finance-approvals", "/finance/ap-reconciliation",
                "/finance/budget", "/finance/payroll-adjustments", "/finance/payroll-payments", "/master-data"));
        if (global || finance || manager) pages.add("/finance/bonus");
        if (global || sales || supply) pages.addAll(List.of("/terminal-warning", "/terminal-ranking",
                "/terminal-sku", "/terminal-email"));
        if (global || sales || supply || finance) pages.add("/terminal-review");
        if (global || sales) pages.add("/sales-performance");
        if (global || sales || finance) pages.add("/sales/tob");
        if (global || supply) pages.addAll(List.of("/supply-chain", "/supply-chain/inventory",
                "/supply-chain/procurement", "/supply-chain/production", "/supply-chain/planning"));
        if (admin || member || hr || dept) pages.addAll(List.of("/kb", "/kb/:kbId/documents", "/eval", "/dashboard"));
        if (global || hr) pages.add("/audit");
        if (global) pages.add("/acceptance");
        return Map.of("pages", pages, "masterWrite", global, "orgWrite", global || hr, "bindAccount", admin,
                "salesScope", "SALES_REP".equals(role) ? "SELF" : "SALES_MANAGER".equals(role) ? "REGION"
                        : (global || finance || manager ? "ALL" : "NONE"));
    }
}
