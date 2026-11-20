package com.jiangwei.ragkb.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BizException 业务异常单元测试。
 */
@DisplayName("BizException 测试")
class BizExceptionTest {

    @Test
    @DisplayName("构造异常时code和message正确")
    void testConstructor() {
        BizException e = new BizException(500, "服务器内部错误");
        assertEquals(500, e.getCode());
        assertEquals("服务器内部错误", e.getMessage());
    }

    @Test
    @DisplayName("forbidden 工厂方法返回403异常")
    void testForbidden() {
        BizException e = BizException.forbidden("无权访问");
        assertEquals(403, e.getCode());
        assertEquals("无权访问", e.getMessage());
        assertTrue(e instanceof RuntimeException);
    }

    @Test
    @DisplayName("notFound 工厂方法返回404异常")
    void testNotFound() {
        BizException e = BizException.notFound("资源不存在");
        assertEquals(404, e.getCode());
        assertEquals("资源不存在", e.getMessage());
    }

    @Test
    @DisplayName("badRequest 工厂方法返回400异常")
    void testBadRequest() {
        BizException e = BizException.badRequest("参数错误");
        assertEquals(400, e.getCode());
        assertEquals("参数错误", e.getMessage());
    }

    @Test
    @DisplayName("getCode 返回构造时传入的code")
    void testGetCode() {
        BizException e = new BizException(418, "I'm a teapot");
        assertEquals(418, e.getCode());
    }
}
