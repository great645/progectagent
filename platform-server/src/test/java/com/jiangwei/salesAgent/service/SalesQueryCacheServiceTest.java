package com.jiangwei.salesAgent.service;

import com.jiangwei.salesAgent.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * SalesQueryCacheService 单元测试。
 *
 * 覆盖：
 * 1. 缓存命中：从 Redis 直接返回
 * 2. 缓存未命中：调用 queryService 查询并写入 Redis
 * 3. 不同 regionId 构造不同 cacheKey
 * 4. regionId 为 null 时 cacheKey 用 "all"
 * 5. TTL 配置变化会传递给 Redis
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("SalesQueryCacheService 测试")
class SalesQueryCacheServiceTest {

    @Mock
    private SalesQueryService queryService;
    @Mock
    private RedisTemplate<String, Object> redisTemplate;
    @Mock
    private ValueOperations<String, Object> valueOps;

    private SalesQueryCacheService cacheService;

    private final LocalDate start = LocalDate.of(2026, 1, 1);
    private final LocalDate end = LocalDate.of(2026, 3, 31);

    @BeforeEach
    void setUp() {
        UserContext.set(new UserContext.UserInfo(
                2L, "zhangwei", "SALES_REP", 1L, 2L));
        // 直接通过构造器注入依赖（不依赖 Spring）
        cacheService = new SalesQueryCacheService(queryService, redisTemplate);
        // 设置默认 TTL
        ReflectionTestUtils.setField(cacheService, "cacheTtlSeconds", 300L);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(queryService.userCacheKey()).thenReturn("SALES_REP:2:2:1");
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("缓存命中：直接从 Redis 返回，不调用 queryService")
    void testQueryTotalAmountCached_Hit() {
        String expectedKey = "total_amount:SALES_REP:2:2:1:1:2026-01-01:2026-03-31";
        when(valueOps.get(expectedKey)).thenReturn("12345.67");

        BigDecimal result = cacheService.queryTotalAmountCached(1L, start, end);

        assertEquals(0, result.compareTo(new BigDecimal("12345.67")));
        verify(queryService, never()).queryTotalAmount(any(), any(), any());
        verify(valueOps, never()).set(any(String.class), any(), any(Duration.class));
    }

    @Test
    @DisplayName("缓存未命中：调用 queryService 并写入 Redis")
    void testQueryTotalAmountCached_Miss() {
        String expectedKey = "total_amount:SALES_REP:2:2:1:1:2026-01-01:2026-03-31";
        when(valueOps.get(expectedKey)).thenReturn(null);
        when(queryService.queryTotalAmount(1L, start, end))
                .thenReturn(new BigDecimal("9999.99"));

        BigDecimal result = cacheService.queryTotalAmountCached(1L, start, end);

        assertEquals(0, result.compareTo(new BigDecimal("9999.99")));
        verify(queryService, times(1)).queryTotalAmount(1L, start, end);
        verify(valueOps, times(1)).set(
                eq(expectedKey), eq("9999.99"), eq(Duration.ofSeconds(300)));
    }

    @Test
    @DisplayName("regionId 为 null 时 cacheKey 使用 'all'")
    void testQueryTotalAmountCached_AllRegion() {
        String expectedKey = "total_amount:SALES_REP:2:2:1:all:2026-01-01:2026-03-31";
        when(valueOps.get(expectedKey)).thenReturn(null);
        when(queryService.queryTotalAmount(null, start, end))
                .thenReturn(new BigDecimal("50000"));

        BigDecimal result = cacheService.queryTotalAmountCached(null, start, end);

        assertEquals(0, result.compareTo(new BigDecimal("50000")));
        verify(queryService, times(1)).queryTotalAmount(null, start, end);
    }

    @Test
    @DisplayName("缓存命中返回的字符串能正确转为 BigDecimal")
    void testQueryTotalAmountCached_HitStringFormat() {
        String key = "total_amount:SALES_REP:2:2:1:2:2026-01-01:2026-03-31";
        when(valueOps.get(key)).thenReturn("3.14159");

        BigDecimal result = cacheService.queryTotalAmountCached(2L, start, end);

        assertEquals(0, result.compareTo(new BigDecimal("3.14159")));
    }

    @Test
    @DisplayName("TTL 配置变化会传递给 Redis")
    void testQueryTotalAmountCached_CustomTtl() {
        ReflectionTestUtils.setField(cacheService, "cacheTtlSeconds", 60L);

        String key = "total_amount:SALES_REP:2:2:1:1:2026-01-01:2026-03-31";
        when(valueOps.get(key)).thenReturn(null);
        when(queryService.queryTotalAmount(1L, start, end))
                .thenReturn(BigDecimal.ZERO);

        cacheService.queryTotalAmountCached(1L, start, end);

        verify(valueOps, times(1)).set(
                eq(key), eq("0"), eq(Duration.ofSeconds(60)));
    }
}
