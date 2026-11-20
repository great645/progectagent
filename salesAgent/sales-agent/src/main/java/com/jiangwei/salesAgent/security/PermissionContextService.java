package com.jiangwei.salesAgent.security;

import com.jiangwei.salesAgent.entity.SalesRep;
import com.jiangwei.salesAgent.repository.SalesRepRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Locale;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 工具执行线程的权限上下文服务。
 *
 * <p>LangChain4j 的工具可能在模型回调线程或自定义线程池中执行，
 * Servlet 线程上的 {@link UserContext} ThreadLocal 会在跨线程时丢失。
 * 之前的实现里“无上下文”被当作“不限制”，直接导致销售角色越权看到全公司数据。</p>
 *
 * <p>现在会话 ID 统一由服务端加上用户前缀（{@code u{userId}:sessionId}），
 * 工具执行前根据该 ID 从数据库重新加载用户身份，并在 finally 中清理，
 * 保证每个工具调用都运行在正确的权限上下文中。</p>
 */
@Component
@RequiredArgsConstructor
public class PermissionContextService {

    private static final Set<String> VALID_ROLES =
            Set.of("SALES_REP", "SALES_MANAGER", "SALES_DIRECTOR");

    private static final String MEMORY_ID_PREFIX = "u";

    private final SalesRepRepository repRepository;

    /**
     * 在正确的用户上下文中执行工具逻辑。
     */
    public String execute(Object memoryId, Supplier<String> action) {
        UserContext.UserInfo previous = UserContext.get();
        try {
            UserContext.set(resolve(memoryId));
            return action.get();
        } finally {
            if (previous == null) {
                UserContext.clear();
            } else {
                UserContext.set(previous);
            }
        }
    }

    /**
     * 根据服务端生成的会话 ID 解析用户身份。
     * 格式：{@code u{userId}:{sessionId}}；任何非法格式一律拒绝。
     */
    public UserContext.UserInfo resolve(Object memoryId) {
        if (memoryId == null) {
            throw new SecurityException("缺少会话身份，拒绝访问");
        }
        String raw = memoryId.toString();
        int separator = raw.indexOf(':');
        if (!raw.startsWith(MEMORY_ID_PREFIX) || separator <= 1) {
            throw new SecurityException("非法的会话身份，拒绝访问");
        }

        long userId;
        try {
            userId = Long.parseLong(raw.substring(1, separator));
        } catch (NumberFormatException e) {
            throw new SecurityException("非法的用户标识，拒绝访问");
        }

        SalesRep rep = repRepository.findById(userId)
                .orElseThrow(() -> new SecurityException("用户不存在或已被删除，拒绝访问"));

        String role = rep.getRole() == null ? "" : rep.getRole().toUpperCase(Locale.ROOT);
        if (!VALID_ROLES.contains(role)) {
            throw new SecurityException("未知角色，拒绝访问");
        }
        if (!"SALES_DIRECTOR".equals(role) && rep.getRegionId() == null) {
            throw new SecurityException("用户未绑定大区，拒绝访问");
        }

        Long scopedRepId = "SALES_REP".equals(role) ? rep.getId() : null;
        String username = rep.getUsername() != null ? rep.getUsername() : rep.getName();
        return new UserContext.UserInfo(rep.getId(), username, role, rep.getRegionId(), scopedRepId);
    }

    /**
     * 生成带用户前缀的会话 ID，用于隔离不同用户的对话记忆。
     */
    public String scopedMemoryId(UserContext.UserInfo user, String sessionId) {
        if (user == null || user.userId() == null) {
            throw new SecurityException("未登录，拒绝访问");
        }
        String sid = (sessionId == null || sessionId.isBlank()) ? "default" : sessionId;
        return MEMORY_ID_PREFIX + user.userId() + ":" + sid;
    }
}
