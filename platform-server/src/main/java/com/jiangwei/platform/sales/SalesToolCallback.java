package com.jiangwei.platform.sales;

import com.jiangwei.salesAgent.security.UserContext;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

/**
 * 工具执行前把 {@link ToolContext} 里的销售身份恢复到 {@link UserContext}。
 *
 * <p>P5 过渡方案：销售 service / 工具方法体继续读 UserContext，
 * 由本装饰器在工具线程上 set/clear，避免一次性改 12 个工具和 249 个测试。</p>
 */
public class SalesToolCallback implements ToolCallback {

    private final ToolCallback delegate;

    public SalesToolCallback(ToolCallback delegate) {
        this.delegate = delegate;
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return delegate.getToolDefinition();
    }

    @Override
    public String call(String toolInput) {
        // 无上下文调用一律拒绝，保持 fail-closed
        throw new SecurityException("缺少工具执行上下文，拒绝访问销售数据");
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        UserContext.UserInfo principal = resolve(toolContext);
        UserContext.UserInfo previous = UserContext.get();
        try {
            UserContext.set(principal);
            return delegate.call(toolInput, toolContext);
        } finally {
            if (previous == null) {
                UserContext.clear();
            } else {
                UserContext.set(previous);
            }
        }
    }

    private UserContext.UserInfo resolve(ToolContext toolContext) {
        if (toolContext == null || toolContext.getContext() == null) {
            throw new SecurityException("缺少工具执行上下文，拒绝访问销售数据");
        }
        Object principal = toolContext.getContext().get("principal");
        if (!(principal instanceof UserContext.UserInfo info) || info.userId() == null) {
            throw new SecurityException("非法的工具执行身份，拒绝访问销售数据");
        }
        return info;
    }
}
