package com.jiangwei.platform.sales;

import com.fasterxml.jackson.databind.ObjectMapper;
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

    private static final ObjectMapper JSON = new ObjectMapper();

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
        Long previousRagUserId = com.jiangwei.ragkb.security.UserContext.getUserId();
        String previousRagDept = com.jiangwei.ragkb.security.UserContext.getDepartmentId();
        String previousRagRole = com.jiangwei.ragkb.security.UserContext.getRole();
        try {
            UserContext.set(principal);
            Object deptObj = toolContext.getContext() == null
                    ? null : toolContext.getContext().get("departmentId");
            String deptId = deptObj == null ? "" : String.valueOf(deptObj);
            com.jiangwei.ragkb.security.UserContext.set(
                    principal.userId(), deptId,
                    principal.role() == null ? "USER" : principal.role());
            // Spring AI 的 MethodToolCallback 会把 String 返回值再 JSON 编码一次，
            // 结果形如 "\"CHART_JSON:{...}\""；这里先还原成原始文本。
            String result = normalize(delegate.call(toolInput, toolContext));
            Object collector = toolContext.getContext().get("chartCollector");
            if (collector instanceof ChartCollector chartCollector
                    && result != null && result.startsWith("CHART_JSON:")) {
                chartCollector.set(result.substring("CHART_JSON:".length()));
                // 不再让模型复述整段 JSON，图表由结构化 chart 事件下发
                return "已生成图表，请在最终回答中用一句话说明图表内容，不要输出 JSON。";
            }
            return result;
        } finally {
            if (previous == null) {
                UserContext.clear();
            } else {
                UserContext.set(previous);
            }
            com.jiangwei.ragkb.security.UserContext.set(previousRagUserId, previousRagDept, previousRagRole);
        }
    }

    private String normalize(String result) {
        if (result == null) return null;
        if (result.length() >= 2 && result.startsWith("\"") && result.endsWith("\"")) {
            try {
                return JSON.readValue(result, String.class);
            } catch (Exception ignored) {
                // 不是合法 JSON 字符串则保持原样
            }
        }
        return result;
    }

    private UserContext.UserInfo resolve(ToolContext toolContext) {
        if (toolContext == null || toolContext.getContext() == null) {
            throw new SecurityException("缺少工具执行上下文，拒绝访问销售数据");
        }
        Object principal = toolContext.getContext().get("principal");
        if (!(principal instanceof UserContext.UserInfo info) || info.userId() == null) {
            throw new SecurityException("非法的工具执行身份，拒绝访问销售数据");
        }
        if (info.role() == null || info.role().isBlank()) {
            throw new SecurityException("非法的工具执行角色，拒绝访问销售数据");
        }
        return info;
    }
}
