package com.jiangwei.ragkb.service;

import com.jiangwei.ragkb.entity.KnowledgeBase;
import com.jiangwei.ragkb.exception.BizException;
import com.jiangwei.ragkb.repository.KbPermissionRepository;
import com.jiangwei.ragkb.repository.KnowledgeBaseRepository;
import com.jiangwei.ragkb.security.UserContext;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class PermissionService {

    private final KbPermissionRepository permissionRepository;
    private final KnowledgeBaseRepository kbRepository;

    /** 检查当前用户对知识库是否有读权限 */
    public void requireRead(Long kbId) {
        if (isSalesRole()) {
            // 销售角色不再拥有知识库 ACL，但允许读公开库
            boolean isPublic = kbRepository.findById(kbId)
                    .map(KnowledgeBase::getIsPublic)
                    .orElse(false);
            if (isPublic) return;
            throw BizException.forbidden("销售角色只能访问公开知识库");
        }
        if (UserContext.isAdmin()) return;  // 管理员直接放行

        // 知识库是公开的——注意不能用 ifPresent + return，lambda 里的 return 只退出 lambda 本身
        boolean isPublic = kbRepository.findById(kbId)
                .map(KnowledgeBase::getIsPublic)
                .orElse(false);
        if (isPublic) return;

        // 检查用户或部门权限
        String userId = String.valueOf(UserContext.getUserId());
        String deptId = UserContext.getDepartmentId();

        boolean hasPermission = permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(
                kbId, "USER", userId)
                || permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(
                kbId, "DEPARTMENT", deptId);

        if (!hasPermission) {
            throw BizException.forbidden("无权访问该知识库");
        }
    }

    /** 检查当前用户对知识库是否有写权限 */
    public void requireWrite(Long kbId) {
        if (isSalesRole()) {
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
            throw BizException.forbidden("需要管理员权限");
        }
    }

    /**
     * P0 修复：要求当前用户已登录。
     * 在异步线程 / 拦截器未触达的场景下提供兜底保护。
     */
    public void requireLogin() {
        if (UserContext.getUserId() == null || UserContext.getUserId() == 0L) {
            throw BizException.unauthorized("请先登录");
        }
    }
}