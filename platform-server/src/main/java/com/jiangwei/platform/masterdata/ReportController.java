package com.jiangwei.platform.masterdata;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.ragkb.dto.ApiResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 受控终端报告：静态 HTML 已从 web 根目录移入后端 classpath，
 * 必须登录且属于终端数据角色；未登录/越权不再能直接读取报告。
 *
 * <p>D11：静态 HTML 明确标注为历史快照，响应顶部注入当前数据库批次统计；
 * /current/** 接口与 /current/ranking.html 直接由数据库生成当前口径数据。</p>
 */
@RestController
@RequestMapping("/api/v1/reports")
@RequiredArgsConstructor
@Slf4j
public class ReportController {

    private final TerminalReportService terminalReportService;
    private final AuditLogService auditLogService;

    private static final Set<String> ALLOWED = Set.of(
            "terminal-ranking.html", "terminal-email.html", "terminal-warning.html");

    @GetMapping(value = "/{fileName:.+}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> report(@PathVariable String fileName) throws IOException {
        String role = requireReportRole();
        if (!ALLOWED.contains(fileName)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "报告不存在");
        }
        ClassPathResource resource = new ClassPathResource("reports/" + fileName);
        if (!resource.exists()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "报告不存在");
        }
        String html = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        try {
            html = injectBanner(html, terminalReportService.snapshotBanner(fileName, null));
        } catch (Exception e) {
            log.warn("生成终端报告快照横幅失败，按历史快照原样返回: {}", e.getMessage());
            html = injectBanner(html,
                    "<div id=\"dsh-report-snapshot-banner\" style=\"background:#fff7e6;color:#7c2d12;"
                            + "font:13px/1.6 'Microsoft YaHei',sans-serif;padding:10px 16px;\">"
                            + "本报告为历史静态快照（批次 " + TerminalReportService.STATIC_SNAPSHOT_BATCH
                            + "，生成于 " + TerminalReportService.STATIC_SNAPSHOT_DATE
                            + "）；当前数据库统计暂不可用，请稍后通过 /api/v1/reports/current/summary 查询。</div>");
        }
        try {
            auditLogService.log("REPORT_READ", "report:" + fileName, fileName,
                    "读取终端报告 " + fileName + "，角色=" + role + "（静态快照已标注）");
        } catch (Exception ignored) {
            // 审计失败不阻断报告查看
        }
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .body(html);
    }

    @GetMapping("/current/summary")
    public ApiResponse<Map<String, Object>> currentSummary(
            @RequestParam(required = false) String batch_ym,
            @RequestParam(required = false) String batchYm) {
        requireReportRole();
        String batch = batch_ym != null && !batch_ym.isBlank() ? batch_ym : batchYm;
        Map<String, Object> result = terminalReportService.summary(batch);
        auditCurrent("CURRENT_SUMMARY", batch);
        return ApiResponse.ok(result);
    }

    @GetMapping("/current/ranking")
    public ApiResponse<Map<String, Object>> currentRanking(
            @RequestParam(required = false) String batch_ym,
            @RequestParam(required = false) String batchYm,
            @RequestParam(required = false) Integer topN) {
        requireReportRole();
        String batch = batch_ym != null && !batch_ym.isBlank() ? batch_ym : batchYm;
        Map<String, Object> summary = terminalReportService.summary(batch);
        List<Map<String, Object>> rows = terminalReportService.ranking(
                String.valueOf(summary.get("batchYm")), topN);
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("batchYm", summary.get("batchYm"));
        result.put("dataSource", "DATABASE");
        result.put("staticReportIsHistoricalSnapshot", true);
        result.put("rows", rows);
        auditCurrent("CURRENT_RANKING", batch);
        return ApiResponse.ok(result);
    }

    @GetMapping("/current/email")
    public ApiResponse<Map<String, Object>> currentEmail(
            @RequestParam(required = false) String batch_ym,
            @RequestParam(required = false) String batchYm) {
        requireReportRole();
        String batch = batch_ym != null && !batch_ym.isBlank() ? batch_ym : batchYm;
        Map<String, Object> result = terminalReportService.emailView(batch);
        auditCurrent("CURRENT_EMAIL", batch);
        return ApiResponse.ok(result);
    }

    @GetMapping("/current/batches")
    public ApiResponse<List<String>> currentBatches() {
        requireReportRole();
        return ApiResponse.ok(terminalReportService.batches());
    }

    @GetMapping(value = "/current/ranking.html", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> currentRankingHtml(
            @RequestParam(required = false) String batch_ym,
            @RequestParam(required = false) String batchYm,
            @RequestParam(required = false) Integer topN) {
        requireReportRole();
        String batch = batch_ym != null && !batch_ym.isBlank() ? batch_ym : batchYm;
        String html = terminalReportService.rankingHtml(batch, topN);
        auditCurrent("CURRENT_RANKING_HTML", batch);
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .body(html);
    }

    private String requireReportRole() {
        StpUtil.checkLogin();
        String role = String.valueOf(StpUtil.getSession().get("role"));
        if ("SALES_REP".equals(role) || "SALES_MANAGER".equals(role)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "该报告包含全公司数据，尚未按个人或区域裁剪，暂不可查看");
        }
        boolean terminalRole = "ADMIN".equals(role) || "MANAGEMENT".equals(role)
                || "SUPPLY_CHAIN".equals(role) || "SALES_DIRECTOR".equals(role);
        if (!terminalRole) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权查看终端报告");
        }
        return role;
    }

    private String injectBanner(String html, String banner) {
        int bodyIdx = html.toLowerCase(java.util.Locale.ROOT).indexOf("<body");
        if (bodyIdx >= 0) {
            int tagEnd = html.indexOf('>', bodyIdx);
            if (tagEnd > 0) {
                return html.substring(0, tagEnd + 1) + banner + html.substring(tagEnd + 1);
            }
        }
        return banner + html;
    }

    private void auditCurrent(String operation, String batch) {
        try {
            Object role = StpUtil.getSession().get("role");
            auditLogService.log(operation, "report:current", batch,
                    "读取当前数据库终端报告数据，批次=" + batch + "，角色=" + role);
        } catch (Exception ignored) {
            // 审计失败不阻断查询
        }
    }
}
