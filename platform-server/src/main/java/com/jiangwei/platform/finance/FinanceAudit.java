package com.jiangwei.platform.finance;

import com.jiangwei.platform.audit.AuditLogService;

/**
 * 财务审计辅助：保证消息单行（AuditLogService 手工拼 JSON，换行/Tab 会导致 jsonb 写入失败）。
 */
public final class FinanceAudit {

    private FinanceAudit() {
    }

    public static void log(AuditLogService audit, String operation, String resource, Object resourceId, String message) {
        if (audit == null) return;
        String clean = message == null ? "" : message.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ');
        audit.log(operation, resource, resourceId, clean);
    }

    public static void strict(AuditLogService audit, String operation, String resource, Object resourceId, String message) {
        audit.logStrict(operation, resource, resourceId, message);
    }

    public static String stageDetail(CurrentActor.Actor actor, String before, String after, String decision, String comment) {
        String cmt = comment == null ? "" : comment.replace("|", "/");
        return "actor=" + actor.name() + "(userId=" + actor.userId() + ",role=" + actor.role() + "); before=" + before
                + "; after=" + after + "; decision=" + (decision == null ? "" : decision)
                + (cmt.isBlank() ? "" : "; comment=" + cmt);
    }
}
