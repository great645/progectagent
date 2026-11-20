package com.jiangwei.salesAgent.agent;

import com.jiangwei.salesAgent.security.PermissionContextService;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import dev.langchain4j.service.tool.DefaultToolExecutor;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderRequest;
import dev.langchain4j.service.tool.ToolProviderResult;
import lombok.RequiredArgsConstructor;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 在工具执行线程上恢复用户权限上下文的 ToolProvider。
 *
 * <p>标准 {@code tools(...)} 注册方式不会把 Servlet 线程的 ThreadLocal
 * 带到 LangChain4j 的工具执行线程；这里包装每个 {@link ToolExecutor}，
 * 在真正执行工具前根据服务端会话 ID 恢复 {@code UserContext}。</p>
 */
@RequiredArgsConstructor
public class PermissionAwareToolProvider implements ToolProvider {

    private final List<ToolBinding> bindings;
    private final PermissionContextService permissionContextService;

    public PermissionAwareToolProvider(Collection<Object> toolObjects,
                                       PermissionContextService permissionContextService) {
        this.permissionContextService = permissionContextService;
        List<ToolBinding> list = new ArrayList<>();
        for (Object toolObject : toolObjects) {
            for (Method method : toolObject.getClass().getMethods()) {
                if (method.isAnnotationPresent(Tool.class)) {
                    list.add(new ToolBinding(toolObject, method));
                }
            }
        }
        this.bindings = List.copyOf(list);
    }

    @Override
    public ToolProviderResult provideTools(ToolProviderRequest request) {
        Map<ToolSpecification, ToolExecutor> tools = new LinkedHashMap<>();
        for (ToolBinding binding : bindings) {
            ToolSpecification specification = ToolSpecifications.toolSpecificationFrom(binding.method());
            ToolExecutor delegate = new DefaultToolExecutor(binding.target(), binding.method());
            tools.put(specification, (request1, memoryId) ->
                    permissionContextService.execute(memoryId,
                            () -> delegate.execute(request1, memoryId)));
        }
        return new ToolProviderResult(tools);
    }

    private record ToolBinding(Object target, Method method) {
    }
}
