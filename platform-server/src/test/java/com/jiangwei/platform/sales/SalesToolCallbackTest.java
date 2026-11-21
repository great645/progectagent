package com.jiangwei.platform.sales;

import com.jiangwei.salesAgent.security.UserContext;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SalesToolCallbackTest {

    private static ToolCallback chartCallback() {
        ToolDefinition definition = ToolDefinition.builder()
                .name("generateLineChart")
                .description("chart")
                .inputSchema("{}")
                .build();
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return definition;
            }

            @Override
            public String call(String toolInput) {
                return "unused";
            }

            @Override
            public String call(String toolInput, ToolContext toolContext) {
                return "CHART_JSON:{\"title\":{\"text\":\"趋势\"}}";
            }
        };
    }

    @Test
    void capturesChartJsonAndReturnsShortText() {
        ChartCollector collector = new ChartCollector();
        UserContext.UserInfo principal =
                new UserContext.UserInfo(1L, "liming", "SALES_MANAGER", 1L, 1L);
        ToolContext context = new ToolContext(Map.of(
                "principal", principal,
                "chartCollector", collector));

        String result = new SalesToolCallback(chartCallback()).call("{}", context);

        assertTrue(result.contains("已生成图表"));
        assertEquals("{\"title\":{\"text\":\"趋势\"}}", collector.get());
    }

    @Test
    void normalizesJsonQuotedChartResult() {
        ToolDefinition definition = ToolDefinition.builder()
                .name("generateLineChart")
                .description("chart")
                .inputSchema("{}")
                .build();
        ToolCallback delegate = new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return definition;
            }

            @Override
            public String call(String toolInput) {
                return "unused";
            }

            @Override
            public String call(String toolInput, ToolContext toolContext) {
                // Spring AI MethodToolCallback 可能把 String 结果再 JSON 编码一次
                return "\"CHART_JSON:{\\\"a\\\":1}\"";
            }
        };
        ChartCollector collector = new ChartCollector();
        UserContext.UserInfo principal =
                new UserContext.UserInfo(1L, "liming", "SALES_MANAGER", 1L, 1L);
        ToolContext context = new ToolContext(Map.of(
                "principal", principal,
                "chartCollector", collector));

        String result = new SalesToolCallback(delegate).call("{}", context);

        assertTrue(result.contains("已生成图表"));
        assertEquals("{\"a\":1}", collector.get());
    }

    @Test
    void rejectsMissingPrincipal() {
        ChartCollector collector = new ChartCollector();
        ToolContext context = new ToolContext(Map.of("chartCollector", collector));

        assertThrows(SecurityException.class,
                () -> new SalesToolCallback(chartCallback()).call("{}", context));
    }
}
