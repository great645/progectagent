package com.jiangwei.platform.audit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class AuditLogServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private static class CapturingJdbcTemplate extends JdbcTemplate {
        final List<Object[]> calls = new ArrayList<>();
        RuntimeException failure;

        @Override
        public int update(String sql, Object... args) {
            if (failure != null) throw failure;
            calls.add(args);
            return 1;
        }
    }

    @Test
    @DisplayName("审计 detail 正确转义引号/换行/控制字符，生成合法 JSON")
    void writesValidJsonDetail() {
        CapturingJdbcTemplate jdbc = new CapturingJdbcTemplate();
        AuditLogService service = new AuditLogService(jdbc, objectMapper);
        String message = "登录\"失败\"\n换行\t制表\u0001结束";

        service.logAs(1L, "alice", "ADMIN", "LOGIN_FAILED", "auth", null, message);

        assertEquals(1, jdbc.calls.size());
        String detailJson = String.valueOf(jdbc.calls.get(0)[6]);
        try {
            JsonNode node = objectMapper.readTree(detailJson);
            assertEquals(message, node.get("message").asText());
        } catch (Exception e) {
            fail("审计 detail 不是合法 JSON: " + detailJson);
        }
    }

    @Test
    @DisplayName("审计入库失败不阻断主流程，但持久化到本地兜底日志")
    void fallbackFileWrittenWhenDbFails(@TempDir Path tempDir) throws Exception {
        CapturingJdbcTemplate jdbc = new CapturingJdbcTemplate();
        jdbc.failure = new RuntimeException("db down");
        AuditLogService service = new AuditLogService(jdbc, objectMapper);
        ReflectionTestUtils.setField(service, "fallbackDir", tempDir.toString());

        assertDoesNotThrow(() -> service.logAs(7L, "bob", "FINANCE",
                "RAW_TABLE_READ", "raw:fin_invoice", "fin_invoice", "读取敏感表"));

        Path fallback = tempDir.resolve("jiangwei-audit-fallback.jsonl");
        assertTrue(Files.exists(fallback));
        String line = Files.readString(fallback);
        assertTrue(line.contains("RAW_TABLE_READ"));
        assertTrue(line.contains("\"userId\":7"));
        assertTrue(line.contains("db down"));
    }

    @Test
    @DisplayName("高敏写审计使用严格模式，入库失败抛出异常由事务回滚")
    void strictModeThrowsWhenDbFails() {
        CapturingJdbcTemplate jdbc = new CapturingJdbcTemplate();
        jdbc.failure = new RuntimeException("db down");
        AuditLogService service = new AuditLogService(jdbc, objectMapper);

        assertThrows(RuntimeException.class,
                () -> service.logStrict("KB_DOCUMENT_UPLOAD", "kb_document", 1L, "上传"));
    }

    @Test
    @DisplayName("结构化 detail 保留业务字段")
    void structuredDetailSupported() {
        CapturingJdbcTemplate jdbc = new CapturingJdbcTemplate();
        AuditLogService service = new AuditLogService(jdbc, objectMapper);

        service.logStrictAs(9L, "USER_REGISTER", "sys_user", 88L,
                Map.of("message", "注册", "decision", "APPROVED"));

        String detailJson = String.valueOf(jdbc.calls.get(0)[6]);
        assertTrue(detailJson.contains("USER_REGISTER".isEmpty() ? "" : "APPROVED"));
        assertEquals("USER_REGISTER", jdbc.calls.get(0)[3]);
    }
}
