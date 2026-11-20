package com.jiangwei.ragkb.dto;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ApiResponse 通用响应 DTO 测试。
 */
@DisplayName("ApiResponse 测试")
class ApiResponseTest {

    @Test
    @DisplayName("ok 工厂方法: code=200, message=success")
    void testOk() {
        ApiResponse<String> r = ApiResponse.ok("hello");
        assertEquals(200, r.getCode());
        assertEquals("success", r.getMessage());
        assertEquals("hello", r.getData());
    }

    @Test
    @DisplayName("ok 泛型可承载任意类型")
    void testOkGenericTypes() {
        ApiResponse<Integer> intResp = ApiResponse.ok(42);
        assertEquals(42, intResp.getData());

        ApiResponse<List<String>> listResp = ApiResponse.ok(List.of("a", "b"));
        assertEquals(2, listResp.getData().size());
    }

    @Test
    @DisplayName("ok(null): data 为 null")
    void testOkWithNull() {
        ApiResponse<Object> r = ApiResponse.ok(null);
        assertEquals(200, r.getCode());
        assertEquals(null, r.getData());
    }

    @Test
    @DisplayName("error 工厂方法: code=500, message=error")
    void testError() {
        ApiResponse<Object> r = ApiResponse.error(500, "服务器内部错误");
        assertEquals(500, r.getCode());
        assertEquals("服务器内部错误", r.getMessage());
        assertEquals(null, r.getData());
    }

    @Test
    @DisplayName("error 自定义code")
    void testErrorCustomCode() {
        ApiResponse<Object> r = ApiResponse.error(403, "Forbidden");
        assertEquals(403, r.getCode());
        assertEquals("Forbidden", r.getMessage());
    }

    @Test
    @DisplayName("@Data Setter/Getter")
    void testDataAnnotation() {
        ApiResponse<String> r = new ApiResponse<>();
        r.setCode(201);
        r.setMessage("Created");
        r.setData("resource");
        assertEquals(201, r.getCode());
        assertEquals("Created", r.getMessage());
        assertEquals("resource", r.getData());
    }

    @Test
    @DisplayName("ok 返回的 ApiResponse 不为 null")
    void testOkNotNull() {
        assertNotNull(ApiResponse.ok("x"));
        assertNotNull(ApiResponse.error(500, "x"));
    }
}
