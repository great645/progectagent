package com.jiangwei.ragkb.service;

import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.ragkb.entity.KnowledgeBase;
import com.jiangwei.ragkb.exception.BizException;
import com.jiangwei.ragkb.repository.KbPermissionRepository;
import com.jiangwei.ragkb.repository.KnowledgeBaseRepository;
import com.jiangwei.ragkb.security.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class PermissionService {

    private final KbPermissionRepository permissionRepository;
    private final KnowledgeBaseRepository kbRepository;
    private final AuditLogService auditLogService;

    /** 检查当前用户对知识库是否有读权限 */
    public void requireRead(Long kbId) {
        if (isSalesRole()) {
            // 销售角色不再拥有知识库 ACL，但允许读公开库
            KnowledgeBase kb = kbRepository.findById(kbId).orElse(null);
            boolean isPublic = kb != null && !Boolean.TRUE.equals(kb.getIsDeleted())
                    && Boolean.TRUE.equals(kb.getIsPublic());
            if (isPublic) return;
            auditDenied("READ", kbId, "销售角色只能访问公开知识库");
            throw BizException.forbidden("销售角色只能访问公开知识库");
        }
        if (UserContext.isAdmin()) return;  // 管理员直接放行

        // 知识库是公开的——注意不能用 ifPresent + return，lambda 里的 return 只退出 lambda 本身
        KnowledgeBase kb = kbRepository.findById(kbId).orElse(null);
        if (kb != null && Boolean.TRUE.equals(kb.getIsDeleted())) {
            auditDenied("READ", kbId, "知识库已删除");
            throw BizException.forbidden("无权访问该知识库");
        }
        boolean isPublic = kb != null && Boolean.TRUE.equals(kb.getIsPublic());
        if (isPublic) return;

        // 检查用户或部门权限
        String userId = String.valueOf(UserContext.getUserId());
        String deptId = UserContext.getDepartmentId();

        boolean hasPermission = permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(
                kbId, "USER", userId)
                || permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(
                kbId, "DEPARTMENT", deptId);

        if (!hasPermission) {
            auditDenied("READ", kbId, "无知识库读权限");
            throw BizException.forbidden("无权访问该知识库");
        }
    }

    /** 检查当前用户对知识库是否有写权限 */
    public void requireWrite(Long kbId) {
        if (isSalesRole()) {
            auditDenied("WRITE", kbId, "销售角色无权访问知识库");
            throw BizException.forbidden("销售角色无权访问知识库");
        }
        if (UserContext.isAdmin()) return;

        String userId = String.valueOf(UserContext.getUserId());
        String deptId = UserContext.getDepartmentId();

        boolean hasWritePermission = permissionRepository
                .existsByKbIdAndSubjectTypeAndSubjectIdAndPermissionIn(
                        kbId, "USER", userId, java.util.List.of("WRITE", "ADMIN"))
                || permissionRepository
                .existsByKbIdAndSubjectTypeAndSubjectIdAndPermissionIn(
                        kbId, "DEPARTMENT", deptId, java.util.List.of("WRITE", "ADMIN"));

        if (!hasWritePermission) {
            auditDenied("WRITE", kbId, "无文档管理权限");
            throw BizException.forbidden("无文档管理权限");
        }
    }

    /**
     * 是否销售角色。销售用户与知识库权限体系隔离。
     */
    private boolean isSalesRole() {
        String role = UserContext.getRole();
        return role != null && role.startsWith("SALES_");
    }

    /**
     * P0 修复：要求当前用户是管理员。
     * 防御深度：在拦截器未及时写入时也能阻止越权。
     */
    public void requireAdmin() {
        if (!UserContext.isAdmin()) {
            auditDenied("ADMIN", null, "需要管理员权限");
            throw BizException.forbidden("需要管理员权限");
        }
    }

    /**
     * P0 修复：要求当前用户已登录。
     * 在异步线程 / 拦截器未触达的场景下提供兜底保护。
     */
    public void requireLogin() {
        if (UserContext.getUserId() == null || UserContext.getUserId() == 0L) {
            auditDenied("LOGIN", null, "未登录");
            throw BizException.unauthorized("请先登录");
        }
    }

    private void auditDenied(String action, Long kbId, String reason) {
        if (auditLogService == null) {
            return;
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("action", action);
        detail.put("reason", reason);
        detail.put("kbId", kbId);
        detail.put("actorRole", UserContext.getRole());
        auditLogService.log("PERMISSION_DENIED", kbId == null ? "kb" : "kb:" + kbId,
                kbId, detail);
    }
}
