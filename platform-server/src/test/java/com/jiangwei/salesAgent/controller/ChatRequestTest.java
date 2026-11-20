package com.jiangwei.salesAgent.controller;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ChatRequest DTO 校验测试。
 */
@DisplayName("ChatRequest DTO 测试")
class ChatRequestTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    @Test
    @DisplayName("正常字段：sessionId 和 message 均非空")
    void testValidRequest() {
        ChatRequest req = new ChatRequest("session-001", "你好");
        Set<ConstraintViolation<ChatRequest>> violations = validator.validate(req);
        assertTrue(violations.isEmpty());
    }

    @Test
    @DisplayName("sessionId 为空字符串：违反 @NotBlank")
    void testEmptySessionId() {
        ChatRequest req = new ChatRequest("", "你好");
        Set<ConstraintViolation<ChatRequest>> violations = validator.validate(req);
        assertEquals(1, violations.size());
        assertTrue(violations.iterator().next().getPropertyPath().toString().contains("sessionId"));
    }

    @Test
    @DisplayName("message 为空字符串：违反 @NotBlank")
    void testEmptyMessage() {
        ChatRequest req = new ChatRequest("session-001", "");
        Set<ConstraintViolation<ChatRequest>> violations = validator.validate(req);
        assertEquals(1, violations.size());
    }

    @Test
    @DisplayName("sessionId 为 null：违反 @NotBlank")
    void testNullSessionId() {
        ChatRequest req = new ChatRequest(null, "你好");
        Set<ConstraintViolation<ChatRequest>> violations = validator.validate(req);
        assertEquals(1, violations.size());
    }

    @Test
    @DisplayName("message 为 null：违反 @NotBlank")
    void testNullMessage() {
        ChatRequest req = new ChatRequest("session-001", null);
        Set<ConstraintViolation<ChatRequest>> violations = validator.validate(req);
        assertEquals(1, violations.size());
    }

    @Test
    @DisplayName("message 超过 2000 字符：违反 @Size")
    void testMessageTooLong() {
        String longMsg = "x".repeat(2001);
        ChatRequest req = new ChatRequest("session-001", longMsg);
        Set<ConstraintViolation<ChatRequest>> violations = validator.validate(req);
        assertEquals(1, violations.size());
        assertTrue(violations.iterator().next().getMessage().contains("2000"));
    }

    @Test
    @DisplayName("message 恰好 2000 字符：合法")
    void testMessageAtBoundary() {
        String msg = "x".repeat(2000);
        ChatRequest req = new ChatRequest("session-001", msg);
        Set<ConstraintViolation<ChatRequest>> violations = validator.validate(req);
        assertTrue(violations.isEmpty());
    }

    @Test
    @DisplayName("record: 字段读取")
    void testRecordFields() {
        ChatRequest req = new ChatRequest("sid", "msg");
        assertEquals("sid", req.sessionId());
        assertEquals("msg", req.message());
    }
}
