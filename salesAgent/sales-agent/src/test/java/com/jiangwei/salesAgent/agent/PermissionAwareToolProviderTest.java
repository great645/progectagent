package com.jiangwei.salesAgent.agent;

import com.jiangwei.salesAgent.entity.SalesRep;
import com.jiangwei.salesAgent.repository.ProductRepository;
import com.jiangwei.salesAgent.repository.SalesRegionRepository;
import com.jiangwei.salesAgent.repository.SalesRepRepository;
import com.jiangwei.salesAgent.security.PermissionContextService;
import com.jiangwei.salesAgent.security.ToolInputValidator;
import com.jiangwei.salesAgent.security.UserContext;
import com.jiangwei.salesAgent.service.SalesQueryService;
import com.jiangwei.salesAgent.tool.AnomalyDetectionTool;
import com.jiangwei.salesAgent.tool.ChartGeneratorTool;
import com.jiangwei.salesAgent.tool.SalesQueryTool;
import com.jiangwei.salesAgent.tool.SalesSummaryTool;
import com.jiangwei.salesAgent.tool.SalesTrendTool;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.service.tool.ToolProviderResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证工具真正执行时能在当前线程恢复 UserContext，
 * 这是流式/异步工具调用不再越权的关键。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("PermissionAwareToolProvider 测试")
class PermissionAwareToolProviderTest {

    @Mock
    private SalesRepRepository repRepository;

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    static class DemoTool {
        @Tool("返回当前线程中恢复的用户 ID")
        public String currentUserId() {
            UserContext.UserInfo info = UserContext.get();
            return info == null ? "null" : String.valueOf(info.userId());
        }
    }

    @Test
    @DisplayName("工具执行线程上能够根据 memoryId 恢复用户上下文")
    void testToolExecutionRestoresContext() {
        SalesRep rep = new SalesRep();
        rep.setId(2L);
        rep.setName("张伟");
        rep.setUsername("zhangwei");
        rep.setRole("SALES_REP");
        rep.setRegionId(1L);
        when(repRepository.findById(2L)).thenReturn(Optional.of(rep));

        PermissionContextService permission = new PermissionContextService(repRepository);
        PermissionAwareToolProvider provider =
                new PermissionAwareToolProvider(List.of(new DemoTool()), permission);

        ToolProviderResult result = provider.provideTools(null);
        String reply = result.toolExecutorByName("currentUserId").execute(
                ToolExecutionRequest.builder()
                        .id("1")
                        .name("currentUserId")
                        .arguments("{}")
                        .build(),
                "u2:session-001");

        assertEquals("2", reply);
        assertNull(UserContext.get(), "工具执行后必须清理 ThreadLocal");
    }

    @Test
    @DisplayName("5 个工具类的全部 @Tool 方法都能正确生成工具规格")
    void testProvideAllToolSpecifications() {
        SalesQueryService queryService = mock(SalesQueryService.class);
        List<Object> tools = List.of(
                new SalesQueryTool(queryService),
                new SalesSummaryTool(queryService, new ToolInputValidator()),
                new SalesTrendTool(queryService),
                new ChartGeneratorTool(queryService),
                new AnomalyDetectionTool(queryService,
                        mock(SalesRegionRepository.class), mock(ProductRepository.class)));

        PermissionContextService permission = mock(PermissionContextService.class);
        ToolProviderResult result =
                new PermissionAwareToolProvider(tools, permission).provideTools(null);

        assertEquals(12, result.tools().size(), "5 个工具类共 12 个 @Tool 方法");
        assertNotNull(result.toolExecutorByName("queryOrders"));
        assertNotNull(result.toolExecutorByName("getSalesSummary"));
        assertNotNull(result.toolExecutorByName("getMonthlyTrend"));
        assertNotNull(result.toolExecutorByName("generatePieChart"));
        assertNotNull(result.toolExecutorByName("detectAllAnomalies"));
    }
}
