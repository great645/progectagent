package com.jiangwei.platform.masterdata;

import cn.dev33.satoken.stp.StpUtil;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * 受控终端报告：静态 HTML 已从 web 根目录移入后端 classpath，
 * 必须登录且属于终端数据角色；未登录/越权不再能直接读取报告。
 */
@RestController
@RequestMapping("/api/v1/reports")
public class ReportController {

    private static final Set<String> ALLOWED = Set.of(
            "terminal-ranking.html", "terminal-email.html", "terminal-warning.html");

    @GetMapping(value = "/{fileName:.+}", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> report(@PathVariable String fileName) throws IOException {
        StpUtil.checkLogin();
        String role = String.valueOf(StpUtil.getSession().get("role"));
        boolean terminalRole = "ADMIN".equals(role) || "MANAGEMENT".equals(role)
                || "SUPPLY_CHAIN".equals(role) || role.startsWith("SALES_");
        if (!terminalRole) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权查看终端报告");
        }
        if (!ALLOWED.contains(fileName)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "报告不存在");
        }
        ClassPathResource resource = new ClassPathResource("reports/" + fileName);
        if (!resource.exists()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "报告不存在");
        }
        String html = new String(resource.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .cacheControl(CacheControl.noStore())
                .body(html);
    }
}
