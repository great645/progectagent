package com.jiangwei.platform.masterdata;

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.platform.audit.AuditLogService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("终端报告 Controller 权限与当前数据接口")
class ReportControllerTest {

    private ReportController controller(TerminalReportService service, AuditLogService audit) {
        return new ReportController(service, audit);
    }

    @Test
    @DisplayName("普通 MEMBER 不可读取报告/当前统计")
    void memberDenied() {
        TerminalReportService service = mock(TerminalReportService.class);
        AuditLogService audit = mock(AuditLogService.class);
        try (MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            SaSession session = mock(SaSession.class);
            when(session.get("role")).thenReturn("MEMBER");
            stp.when(StpUtil::getSession).thenReturn(session);
            ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                    () -> controller(service, audit).report("terminal-ranking.html"));
            assertEquals(HttpStatus.FORBIDDEN, ex.getStatusCode());
            assertThrows(ResponseStatusException.class,
                    () -> controller(service, audit).currentSummary("202611", null));
        }
        verifyNoInteractions(service);
    }

    @Test
    void scopedSalesCannotReadCompanySnapshotsOrLiveRollups() {
        TerminalReportService service=mock(TerminalReportService.class);
        try (MockedStatic<StpUtil> stp=Mockito.mockStatic(StpUtil.class)) {
            SaSession session=mock(SaSession.class);
            stp.when(StpUtil::getSession).thenReturn(session);
            var reports=controller(service,mock(AuditLogService.class));
            for(String role:java.util.List.of("SALES_REP","SALES_MANAGER")) {
                when(session.get("role")).thenReturn(role);
                for(String file:java.util.List.of("terminal-email.html","terminal-ranking.html","terminal-warning.html"))
                    assertEquals(HttpStatus.FORBIDDEN,assertThrows(ResponseStatusException.class,()->reports.report(file)).getStatusCode());
                assertThrows(ResponseStatusException.class,()->reports.currentSummary(null,null));
            }
        }
        verifyNoInteractions(service);
    }

    @Test
    @DisplayName("静态报告仍受控返回，并注入历史快照+当前 DB 统计横幅与读取审计")
    void staticReportInjectsBannerAndAudits() throws Exception {
        TerminalReportService service = mock(TerminalReportService.class);
        when(service.snapshotBanner(eq("terminal-warning.html"), isNull()))
                .thenReturn("<div id=\"dsh-report-snapshot-banner\">历史快照高 52</div>");
        AuditLogService audit = mock(AuditLogService.class);
        try (MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            SaSession session = mock(SaSession.class);
            when(session.get("role")).thenReturn("MANAGEMENT");
            stp.when(StpUtil::getSession).thenReturn(session);
            ResponseEntity<String> response = controller(service, audit).report("terminal-warning.html");
            assertEquals(HttpStatus.OK, response.getStatusCode());
            assertTrue(response.getBody() != null && response.getBody().contains("dsh-report-snapshot-banner"));
            verify(audit).log(eq("REPORT_READ"), eq("report:terminal-warning.html"),
                    eq("terminal-warning.html"), anyString());
        }
    }

    @Test
    @DisplayName("当前汇总/当前排名接口仅终端数据角色可读")
    void currentSummaryAllowedForTerminalRole() {
        TerminalReportService service = mock(TerminalReportService.class);
        when(service.summary("202611")).thenReturn(Map.of("batchYm", "202611", "database", Map.of("high", 52)));
        when(service.ranking("202611", null)).thenReturn(List.of());
        when(service.rankingHtml("202611", null)).thenReturn("<html>当前数据库生成</html>");
        AuditLogService audit = mock(AuditLogService.class);
        try (MockedStatic<StpUtil> stp = Mockito.mockStatic(StpUtil.class)) {
            SaSession session = mock(SaSession.class);
            when(session.get("role")).thenReturn("MANAGEMENT");
            stp.when(StpUtil::getSession).thenReturn(session);
            assertEquals(200, controller(service, audit).currentSummary("202611", null).getCode());
            assertEquals(200, controller(service, audit).currentRanking("202611", null, null).getCode());
            ResponseEntity<String> html = controller(service, audit).currentRankingHtml("202611", null, null);
            assertEquals(HttpStatus.OK, html.getStatusCode());
            assertTrue(html.getBody() != null && html.getBody().contains("当前数据库生成"));
        }
    }
}
