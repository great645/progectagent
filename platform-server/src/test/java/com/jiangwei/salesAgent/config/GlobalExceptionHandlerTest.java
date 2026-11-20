package com.jiangwei.salesAgent.config;

import cn.dev33.satoken.exception.NotLoginException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * GlobalExceptionHandler 单元测试。
 */
@DisplayName("GlobalExceptionHandler 测试")
class GlobalExceptionHandlerTest {

    private final SalesGlobalExceptionHandler handler = new SalesGlobalExceptionHandler();

    @Test
    @DisplayName("NotLoginException: 返回 401")
    void testHandleNotLogin() {
        // NotLoginException 构造器签名: (String type, String tokenValue, String loginId)
        NotLoginException ex = new NotLoginException("未登录", "token-xxx", "login-xxx");
        ResponseEntity<Map<String, String>> response = handler.handleNotLogin(ex);

        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("401", response.getBody().get("code"));
        assertTrue(response.getBody().get("error").contains("未登录"));
    }

    @Test
    @DisplayName("MethodArgumentNotValidException: 返回 400 且包含字段错误")
    void testHandleValidation() {
        MethodArgumentNotValidException ex = mock(MethodArgumentNotValidException.class);
        BindingResult bindingResult = mock(BindingResult.class);
        FieldError fe1 = new FieldError("req", "username", "不能为空");
        FieldError fe2 = new FieldError("req", "message", "长度超限");

        when(ex.getBindingResult()).thenReturn(bindingResult);
        when(bindingResult.getFieldErrors()).thenReturn(List.of(fe1, fe2));

        ResponseEntity<Map<String, Object>> response = handler.handleValidation(ex);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        Map<String, Object> body = response.getBody();
        assertNotNull(body);
        assertEquals("请求参数错误", body.get("error"));
        @SuppressWarnings("unchecked")
        Map<String, String> details = (Map<String, String>) body.get("details");
        assertEquals("不能为空", details.get("username"));
        assertEquals("长度超限", details.get("message"));
    }

    @Test
    @DisplayName("Exception: 返回 500")
    void testHandleGeneral() {
        Exception ex = new RuntimeException("unexpected");
        ResponseEntity<Map<String, String>> response = handler.handleGeneral(ex);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().get("error").contains("服务器内部错误"));
    }
}
