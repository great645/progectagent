package com.jiangwei.ragkb.controller;

import com.jiangwei.ragkb.dto.ApiResponse;
import com.jiangwei.ragkb.security.UserContext;
import com.jiangwei.ragkb.service.TokenMetrics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

/**
 * StatsController 单元测试。
 *
 * 测试重点：
 * 1. Token 统计从 Redis 读取
 * 2. 成本估算公式
 * 3. 字段完整性
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("StatsController 测试")
class StatsControllerTest {

    @Mock
    private TokenMetrics tokenMetrics;

    @InjectMocks
    private StatsController statsController;

    @BeforeEach
    void setUp() {
        UserContext.set(100L, "TECH", "MEMBER");
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("getTokenStats: 正常返回四项统计")
    void testGetTokenStats() {
        when(tokenMetrics.getUserTokens(100L, "embeddingTokens")).thenReturn(1000L);
        when(tokenMetrics.getUserTokens(100L, "contextTokens")).thenReturn(5000L);
        when(tokenMetrics.getUserTokens(100L, "generationTokens")).thenReturn(2000L);

        ApiResponse<Map<String, Object>> response = statsController.getTokenStats();

        Map<String, Object> data = response.getData();
        assertEquals(1000L, data.get("embeddingTokens"));
        assertEquals(5000L, data.get("contextTokens"));
        assertEquals(2000L, data.get("generationTokens"));
        assertEquals(8000L, data.get("totalTokens"));
        assertNotNull(data.get("estimatedCostCny"));
    }

    @Test
    @DisplayName("getTokenStats: 成本估算公式正确（embedding 0.0007/1K + context 0.0008/1K + gen 0.002/1K）")
    void testGetTokenStats_CostFormula() {
        when(tokenMetrics.getUserTokens(100L, "embeddingTokens")).thenReturn(1000L);
        when(tokenMetrics.getUserTokens(100L, "contextTokens")).thenReturn(1000L);
        when(tokenMetrics.getUserTokens(100L, "generationTokens")).thenReturn(1000L);

        ApiResponse<Map<String, Object>> response = statsController.getTokenStats();

        double cost = (double) response.getData().get("estimatedCostCny");
        // 1K * 0.0007 + 1K * 0.0008 + 1K * 0.002 = 0.0035
        assertEquals(0.0035, cost, 0.0001);
    }

    @Test
    @DisplayName("getTokenStats: 全部为0时成本也是0")
    void testGetTokenStats_AllZero() {
        when(tokenMetrics.getUserTokens(100L, "embeddingTokens")).thenReturn(0L);
        when(tokenMetrics.getUserTokens(100L, "contextTokens")).thenReturn(0L);
        when(tokenMetrics.getUserTokens(100L, "generationTokens")).thenReturn(0L);

        ApiResponse<Map<String, Object>> response = statsController.getTokenStats();

        assertEquals(0L, response.getData().get("totalTokens"));
        assertEquals(0.0, response.getData().get("estimatedCostCny"));
    }

    @Test
    @DisplayName("getTokenStats: totalTokens = 3项之和")
    void testGetTokenStats_TotalSum() {
        when(tokenMetrics.getUserTokens(100L, "embeddingTokens")).thenReturn(123L);
        when(tokenMetrics.getUserTokens(100L, "contextTokens")).thenReturn(456L);
        when(tokenMetrics.getUserTokens(100L, "generationTokens")).thenReturn(789L);

        ApiResponse<Map<String, Object>> response = statsController.getTokenStats();

        assertEquals(123L + 456L + 789L, response.getData().get("totalTokens"));
    }

    @Test
    @DisplayName("getTokenStats: code=200, message=success")
    void testGetTokenStats_ResponseEnvelope() {
        when(tokenMetrics.getUserTokens(100L, "embeddingTokens")).thenReturn(0L);
        when(tokenMetrics.getUserTokens(100L, "contextTokens")).thenReturn(0L);
        when(tokenMetrics.getUserTokens(100L, "generationTokens")).thenReturn(0L);

        ApiResponse<Map<String, Object>> response = statsController.getTokenStats();

        assertEquals(200, response.getCode());
        assertEquals("success", response.getMessage());
    }
}
