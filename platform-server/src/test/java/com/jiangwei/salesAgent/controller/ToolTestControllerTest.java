package com.jiangwei.salesAgent.controller;

import com.jiangwei.salesAgent.tool.AnomalyDetectionTool;
import com.jiangwei.salesAgent.tool.ChartGeneratorTool;
import com.jiangwei.salesAgent.tool.SalesQueryTool;
import com.jiangwei.salesAgent.tool.SalesSummaryTool;
import com.jiangwei.salesAgent.tool.SalesTrendTool;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * ToolTestController 单元测试。
 *
 * 覆盖：
 * 1. queryOrders / topReps / regionRanking / topProducts 透传 SalesQueryTool 与 SalesSummaryTool
 * 2. monthOverMonth / yearOverYear / monthlyTrend 透传 SalesTrendTool
 * 3. lineChart / barChart / pieChart 透传 ChartGeneratorTool
 * 4. detectAnomalies 透传 AnomalyDetectionTool
 * 5. 内部 record DTO 字段读取
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("ToolTestController 测试")
class ToolTestControllerTest {

    @Mock
    private SalesQueryTool salesQueryTool;
    @Mock
    private SalesSummaryTool salesSummaryTool;
    @Mock
    private SalesTrendTool salesTrendTool;
    @Mock
    private ChartGeneratorTool chartGeneratorTool;
    @Mock
    private AnomalyDetectionTool anomalyDetectionTool;

    private ToolTestController controller;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        controller = new ToolTestController(
                salesQueryTool,
                salesSummaryTool,
                salesTrendTool,
                chartGeneratorTool,
                anomalyDetectionTool);
    }

    // ==================== SalesQueryTool ====================

    @Test
    @DisplayName("queryOrders: 透传 SalesQueryTool")
    void testQueryOrders() {
        ToolTestController.QueryRequest req = new ToolTestController.QueryRequest(
                "2026-01-01", "2026-03-31", "华东区", 1L, 10);
        when(salesQueryTool.queryOrders("2026-01-01", "2026-03-31", "华东区", 1L, 10))
                .thenReturn("ok");

        assertEquals("ok", controller.queryOrders(req));
        verify(salesQueryTool, times(1))
                .queryOrders("2026-01-01", "2026-03-31", "华东区", 1L, 10);
    }

    // ==================== SalesSummaryTool ====================

    @Test
    @DisplayName("topReps: 透传 SalesSummaryTool.getTopReps")
    void testTopReps() {
        ToolTestController.RankRequest req = new ToolTestController.RankRequest(
                "2026-01-01", "2026-03-31", "华东区", 5);
        when(salesSummaryTool.getTopReps("2026-01-01", "2026-03-31", "华东区", 5))
                .thenReturn("top5");

        assertEquals("top5", controller.topReps(req));
    }

    @Test
    @DisplayName("regionRanking: 透传 SalesSummaryTool.getRegionRanking")
    void testRegionRanking() {
        ToolTestController.RangeRequest req = new ToolTestController.RangeRequest(
                "2026-01-01", "2026-03-31");
        when(salesSummaryTool.getRegionRanking("2026-01-01", "2026-03-31"))
                .thenReturn("ranking");

        assertEquals("ranking", controller.regionRanking(req));
    }

    @Test
    @DisplayName("topProducts: 透传 SalesSummaryTool.getTopProducts")
    void testTopProducts() {
        ToolTestController.ProductRankRequest req = new ToolTestController.ProductRankRequest(
                "2026-01-01", "2026-03-31", 3);
        when(salesSummaryTool.getTopProducts("2026-01-01", "2026-03-31", 3))
                .thenReturn("top3");

        assertEquals("top3", controller.topProducts(req));
    }

    // ==================== SalesTrendTool ====================

    @Test
    @DisplayName("monthOverMonth: 透传 SalesTrendTool.calcMonthOverMonth")
    void testMonthOverMonth() {
        ToolTestController.MomRequest req = new ToolTestController.MomRequest(
                "2026-04-01", "2026-04-30", "2026-03-01", "2026-03-31", "华东区");
        when(salesTrendTool.calcMonthOverMonth(
                "2026-04-01", "2026-04-30", "2026-03-01", "2026-03-31", "华东区"))
                .thenReturn("mom");

        assertEquals("mom", controller.monthOverMonth(req));
    }

    @Test
    @DisplayName("yearOverYear: 透传 SalesTrendTool.calcYearOverYear")
    void testYearOverYear() {
        ToolTestController.YoyRequest req = new ToolTestController.YoyRequest(
                "2026-01-01", "2026-12-31", "华东区");
        when(salesTrendTool.calcYearOverYear("2026-01-01", "2026-12-31", "华东区"))
                .thenReturn("yoy");

        assertEquals("yoy", controller.yearOverYear(req));
    }

    @Test
    @DisplayName("monthlyTrend: 透传 SalesTrendTool.getMonthlyTrend")
    void testMonthlyTrend() {
        ToolTestController.TrendRequest req = new ToolTestController.TrendRequest(6, "华东区");
        when(salesTrendTool.getMonthlyTrend(6, "华东区")).thenReturn("trend");

        assertEquals("trend", controller.monthlyTrend(req));
    }

    // ==================== ChartGeneratorTool ====================

    @Test
    @DisplayName("lineChart: 透传 ChartGeneratorTool.generateLineChart")
    void testLineChart() {
        ToolTestController.LineChartRequest req = new ToolTestController.LineChartRequest(
                6, "华东区", "销售趋势");
        when(chartGeneratorTool.generateLineChart(6, "华东区", "销售趋势"))
                .thenReturn("CHART_JSON:{}");

        assertEquals("CHART_JSON:{}", controller.lineChart(req));
    }

    @Test
    @DisplayName("barChart: 透传 ChartGeneratorTool.generateBarChart")
    void testBarChart() {
        ToolTestController.BarChartRequest req = new ToolTestController.BarChartRequest(
                "region", "2026-01-01", "2026-03-31", "大区对比");
        when(chartGeneratorTool.generateBarChart(
                "region", "2026-01-01", "2026-03-31", "大区对比"))
                .thenReturn("bar");

        assertEquals("bar", controller.barChart(req));
    }

    @Test
    @DisplayName("pieChart: 透传 ChartGeneratorTool.generatePieChart")
    void testPieChart() {
        ToolTestController.PieChartRequest req = new ToolTestController.PieChartRequest(
                "category", "2026-01-01", "2026-03-31", "品类占比");
        when(chartGeneratorTool.generatePieChart(
                "category", "2026-01-01", "2026-03-31", "品类占比"))
                .thenReturn("pie");

        assertEquals("pie", controller.pieChart(req));
    }

    // ==================== AnomalyDetectionTool ====================

    @Test
    @DisplayName("detectAnomalies: 透传 AnomalyDetectionTool.detectAllAnomalies")
    void testDetectAnomalies() {
        when(anomalyDetectionTool.detectAllAnomalies()).thenReturn("anomalies");

        assertEquals("anomalies", controller.detectAnomalies());
    }

    // ==================== 内部 record DTO ====================

    @Test
    @DisplayName("QueryRequest: 字段读取")
    void testQueryRequestRecord() {
        ToolTestController.QueryRequest req = new ToolTestController.QueryRequest(
                "2026-01-01", "2026-03-31", "华东区", 1L, 5);
        assertEquals("2026-01-01", req.startDate());
        assertEquals("2026-03-31", req.endDate());
        assertEquals("华东区", req.regionName());
        assertEquals(1L, req.repId());
        assertEquals(5, req.limit());
    }

    @Test
    @DisplayName("RankRequest: 字段读取")
    void testRankRequestRecord() {
        ToolTestController.RankRequest req = new ToolTestController.RankRequest(
                "2026-01-01", "2026-03-31", "华东区", 10);
        assertEquals("2026-01-01", req.startDate());
        assertEquals(10, req.topN());
    }

    @Test
    @DisplayName("TrendRequest: 字段读取")
    void testTrendRequestRecord() {
        ToolTestController.TrendRequest req = new ToolTestController.TrendRequest(6, "华东区");
        assertEquals(6, req.months());
        assertEquals("华东区", req.regionName());
    }
}
