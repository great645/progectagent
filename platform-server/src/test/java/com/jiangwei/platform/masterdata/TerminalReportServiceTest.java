package com.jiangwei.platform.masterdata;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("终端报告当前数据库口径与静态快照标注")
class TerminalReportServiceTest {

    @Mock
    private JdbcTemplate jdbc;

    private TerminalReportService service() {
        return new TerminalReportService(jdbc);
    }

    private void stubSummary() {
        when(jdbc.queryForList(contains("FROM public.terminal_warning_record WHERE batch_ym = ?"), eq("202611")))
                .thenReturn(List.of(Map.of("total", 120L, "high", 52L, "mid", 49L, "low", 19L,
                        "alerted", 101L, "distinct_terminals", 40L, "distinct_products", 32L)));
        when(jdbc.queryForList(contains("FROM public.terminal_rank WHERE batch_ym = ?"), eq("202611")))
                .thenReturn(List.of(Map.of("row_count", 40L, "terminal_count", 40L,
                        "min_rank", 1L, "max_rank", 40L)));
        when(jdbc.queryForList(contains("FROM public.sku_rank WHERE batch_ym = ?"), eq("202611")))
                .thenReturn(List.of(Map.of("row_count", 32L, "min_rank", 1L, "max_rank", 32L)));
    }

    @Test
    @DisplayName("当前数据库统计与静态报告批次分离，输出快照标记")
    void summaryReportsCurrentDbAndStaticSnapshot() {
        stubSummary();

        Map<String, Object> summary = service().summary("202611");

        assertEquals("202611", summary.get("batchYm"));
        assertEquals(Boolean.TRUE, summary.get("staticReportIsHistoricalSnapshot"));
        assertEquals("2026-11-12", summary.get("staticSnapshotDate"));
        @SuppressWarnings("unchecked")
        Map<String, Object> db = (Map<String, Object>) summary.get("database");
        assertEquals(52L, ((Number) db.get("high")).longValue());
        assertEquals(49L, ((Number) db.get("mid")).longValue());
        assertEquals(19L, ((Number) db.get("low")).longValue());
        assertEquals(120L, ((Number) db.get("total")).longValue());
    }

    @Test
    @DisplayName("静态报告横幅同时标注历史快照并展示当前 DB 数字")
    void bannerMentionsSnapshotAndCurrentCounts() {
        stubSummary();

        String banner = service().snapshotBanner("terminal-email.html", "202611");

        assertTrue(banner.contains("历史快照"));
        assertTrue(banner.contains("2026-11-12"));
        assertTrue(banner.contains("高 52"));
        assertTrue(banner.contains("中 49"));
        assertTrue(banner.contains("低 19"));
        assertTrue(banner.contains("/api/v1/reports/current/summary"));
    }

    @Test
    @DisplayName("非法批次格式 400")
    void invalidBatchRejected() {
        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> service().summary("2026-11"));
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatusCode());
    }

    @Test
    @DisplayName("从 DB 直接生成当前排名 HTML")
    void rankingHtmlFromDatabase() {
        when(jdbc.queryForList(contains("ORDER BY rank_no LIMIT"), eq("202611"), eq(10)))
                .thenReturn(List.of(Map.of("rank_no", 1, "terminal", "云川医药", "cust_type", "医院",
                        "province", "广东省", "amount2026", 56833, "amount2025", 0, "yoy", 12.5)));

        String html = service().rankingHtml("202611", 10);

        assertTrue(html.contains("当前数据库生成"));
        assertTrue(html.contains("云川医药"));
        assertTrue(html.contains("56833"));
    }
}
