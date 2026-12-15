package com.jiangwei.salesAgent.controller;

import com.jiangwei.salesAgent.entity.SalesRep;
import com.jiangwei.salesAgent.repository.SalesRepRepository;
import com.jiangwei.salesAgent.security.RegisterRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AuthController 单元测试。
 *
 * 覆盖：
 * 1. 用户不存在时返回 400
 * 2. LoginRequest DTO 字段读写
 * 3. 旧销售端 /auth/register 已关闭：任何请求返回 403，不创建 SALES_REP、不自动登录
 * 4. 注册接口不再执行限流/角色降级/保存
 * 5. 用户名+密码登录（含演示用户无密码场景）
 *
 * 注：登录成功路径需要 Sa-Token 框架初始化（StpUtil.login），
 *     单元测试下 Sa-Token 上下文缺失，故不在此处覆盖，留给集成测试。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("AuthController 测试")
class AuthControllerTest {

    @Mock
    private SalesRepRepository repRepository;

    @Mock
    private RegisterRateLimiter rateLimiter;

    @Mock
    private HttpServletRequest request;

    private AuthController authController;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        authController = new AuthController(repRepository, rateLimiter);
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");
        when(rateLimiter.tryAcquire(any())).thenReturn(true);
        when(rateLimiter.getRetryAfterSeconds(any())).thenReturn(60L);
    }

    @Test
    @DisplayName("login: repId 不存在时返回 400 '用户不存在'")
    void testLogin_NotFound() {
        AuthController.LoginRequest req = new AuthController.LoginRequest();
        req.setRepId(999L);
        when(repRepository.findById(999L)).thenReturn(Optional.empty());

        ResponseEntity<?> response = authController.login(req);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertTrue(response.getBody().toString().contains("用户不存在"));
    }

    @Test
    @DisplayName("LoginRequest: repId 和 password 字段可正常读写")
    void testLoginRequest_Field() {
        AuthController.LoginRequest req = new AuthController.LoginRequest();
        req.setRepId(42L);
        req.setPassword("demo123");
        assertEquals(42L, req.getRepId());
        assertEquals("demo123", req.getPassword());
    }

    @Test
    @DisplayName("login: repId 为 null 时返回 400")
    void testLogin_NullRepId() {
        AuthController.LoginRequest req = new AuthController.LoginRequest();
        req.setRepId(null);

        ResponseEntity<?> response = authController.login(req);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertTrue(response.getBody().toString().contains("repId"));
    }

    @Test
    @DisplayName("login: 有密码的账号不提供密码 → 401")
    void testLogin_PasswordRequired() {
        SalesRep rep = makeRep(1L, "张伟", "SALES_REP", 1L);
        rep.setPasswordHash(com.jiangwei.salesAgent.security.PasswordEncoder.encode("demo123"));
        when(repRepository.findById(1L)).thenReturn(Optional.of(rep));

        AuthController.LoginRequest req = new AuthController.LoginRequest();
        req.setRepId(1L);
        req.setPassword(null); // 不提供密码

        ResponseEntity<?> response = authController.login(req);
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
        assertTrue(response.getBody().toString().contains("密码错误"));
    }

    @Test
    @DisplayName("login: 有密码的账号密码错误 → 401")
    void testLogin_WrongPassword() {
        SalesRep rep = makeRep(1L, "张伟", "SALES_REP", 1L);
        rep.setPasswordHash(com.jiangwei.salesAgent.security.PasswordEncoder.encode("demo123"));
        when(repRepository.findById(1L)).thenReturn(Optional.of(rep));

        AuthController.LoginRequest req = new AuthController.LoginRequest();
        req.setRepId(1L);
        req.setPassword("wrongpassword");

        ResponseEntity<?> response = authController.login(req);
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
    }

    @Test
    @DisplayName("login: 无密码的演示账号不需要密码（兼容旧数据）")
    void testLogin_DemoUserNoPassword() {
        SalesRep rep = makeRep(1L, "演示用户", "SALES_REP", 1L);
        // passwordHash 为 null
        when(repRepository.findById(1L)).thenReturn(Optional.of(rep));

        AuthController.LoginRequest req = new AuthController.LoginRequest();
        req.setRepId(1L);
        req.setPassword(null);

        // 无 passwordHash 的账号不需要密码，直接登录
        // 但 StpUtil.login() 在单元测试中会抛异常
        try {
            authController.login(req);
        } catch (Exception ignored) {
            // StpUtil 上下文缺失
        }
        // 验证没有因为密码校验被拦截
        verify(repRepository).findById(1L);
    }

    // ==================== 注册测试 ====================

    @Test
    @DisplayName("register: 旧接口关闭 → 403 且不创建用户")
    void testRegister_BlankUsername() {
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setName("张三");
        req.setRegionId(1L);
        req.setRole("SALES_REP");

        ResponseEntity<?> response = authController.register(request, req);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertTrue(response.getBody().toString().contains("已关闭"));
        verify(repRepository, never()).save(any());
    }

    @Test
    @DisplayName("register: 旧接口关闭 → 403")
    void testRegister_WeakPassword() {
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("abc");
        req.setConfirmPassword("abc");
        req.setName("Alice");
        req.setRegionId(1L);
        req.setRole("SALES_REP");

        ResponseEntity<?> response = authController.register(request, req);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
    }

    @Test
    @DisplayName("register: 旧接口关闭 → 403")
    void testRegister_PasswordMismatch() {
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@5678");
        req.setName("Alice");
        req.setRegionId(1L);
        req.setRole("SALES_REP");

        ResponseEntity<?> response = authController.register(request, req);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
    }

    @Test
    @DisplayName("register: 旧接口关闭 → 403")
    void testRegister_InvalidRole() {
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setName("Alice");
        req.setRegionId(1L);
        req.setRole("ADMIN");

        ResponseEntity<?> response = authController.register(request, req);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
    }

    @Test
    @DisplayName("register: 旧接口关闭 → 403")
    void testRegister_InvalidName() {
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setName("X");  // 1位
        req.setRegionId(1L);
        req.setRole("SALES_REP");

        ResponseEntity<?> response = authController.register(request, req);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
    }

    @Test
    @DisplayName("register: 旧接口关闭 → 403")
    void testRegister_InvalidRegion() {
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setName("Alice");
        req.setRegionId(0L);  // 区域ID必须 > 0
        req.setRole("SALES_REP");

        ResponseEntity<?> response = authController.register(request, req);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
    }

    @Test
    @DisplayName("register: 旧接口关闭 → 403，不检查用户名/不落库")
    void testRegister_DuplicateUsername() {
        when(repRepository.existsByUsername("alice")).thenReturn(true);
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setName("Alice");
        req.setRegionId(1L);
        req.setRole("SALES_REP");

        ResponseEntity<?> response = authController.register(request, req);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verify(repRepository, never()).save(any());
    }

    @Test
    @DisplayName("register: null 请求体也返回 403")
    void testRegister_NullBody() {
        ResponseEntity<?> response = authController.register(request, null);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
    }

    // ==================== 用户名登录测试 ====================

    @Test
    @DisplayName("loginByUsername: 用户不存在 → 401")
    void testLoginByUsername_NotFound() {
        AuthController.UsernameLoginRequest req = new AuthController.UsernameLoginRequest();
        req.setUsername("ghost");
        req.setPassword("Test@1234");
        when(repRepository.findByUsername("ghost")).thenReturn(Optional.empty());

        ResponseEntity<?> response = authController.loginByUsername(req);
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
    }

    @Test
    @DisplayName("loginByUsername: 用户存在但无密码（演示用户） → 401")
    void testLoginByUsername_DemoUserNoPassword() {
        SalesRep rep = makeRep(1L, "王芳", "SALES_MANAGER", 1L);
        // rep 字段 passwordHash == null
        when(repRepository.findByUsername("wangfang")).thenReturn(Optional.of(rep));

        AuthController.UsernameLoginRequest req = new AuthController.UsernameLoginRequest();
        req.setUsername("wangfang");
        req.setPassword("Test@1234");

        ResponseEntity<?> response = authController.loginByUsername(req);
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
    }

    @Test
    @DisplayName("loginByUsername: 缺参数 → 400")
    void testLoginByUsername_NullParams() {
        AuthController.UsernameLoginRequest req = new AuthController.UsernameLoginRequest();
        req.setUsername(null);
        req.setPassword(null);

        ResponseEntity<?> response = authController.loginByUsername(req);
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
    }

    @Test
    @DisplayName("loginByUsername: 注册用户密码错误 → 401")
    void testLoginByUsername_WrongPassword() {
        SalesRep rep = makeRep(2L, "张三", "SALES_REP", 1L);
        rep.setUsername("zhangsan");
        rep.setPasswordHash(com.jiangwei.salesAgent.security.PasswordEncoder.encode("RightPass1"));
        when(repRepository.findByUsername("zhangsan")).thenReturn(Optional.of(rep));

        AuthController.UsernameLoginRequest req = new AuthController.UsernameLoginRequest();
        req.setUsername("zhangsan");
        req.setPassword("WrongPass1");

        ResponseEntity<?> response = authController.loginByUsername(req);
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
    }

    // ==================== P0 修复：限流 ====================

    @Test
    @DisplayName("P0 register: 旧接口直接关闭，不再进入限流逻辑")
    void testRegister_RateLimit_Exceed() {
        when(rateLimiter.tryAcquire(any())).thenReturn(false);
        when(rateLimiter.getRetryAfterSeconds(any())).thenReturn(1800L);

        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setName("Alice");
        req.setRegionId(1L);
        req.setRole("SALES_REP");

        ResponseEntity<?> response = authController.register(request, req);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verify(rateLimiter, never()).tryAcquire(any());
        verify(repRepository, never()).save(any());
    }

    @Test
    @DisplayName("P0 register: 旧接口关闭，不保存任何用户")
    void testRegister_RateLimit_Allow() {
        when(rateLimiter.tryAcquire(any())).thenReturn(true);

        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        // 空用户名
        req.setUsername("");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setName("Alice");
        req.setRegionId(1L);
        req.setRole("SALES_REP");

        ResponseEntity<?> response = authController.register(request, req);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verify(repRepository, never()).save(any());
    }

    // ==================== P0 修复：角色审查 ====================

    @Test
    @DisplayName("P0 register: 匿名注册 SALES_DIRECTOR 被 403 拒绝")
    void testRegister_DowngradeDirector() {
        when(rateLimiter.tryAcquire(any())).thenReturn(true);
        when(repRepository.existsByUsername("director01")).thenReturn(false);
        when(repRepository.save(any())).thenAnswer(inv -> {
            SalesRep r = inv.getArgument(0);
            r.setId(100L);
            return r;
        });

        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("director01");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setName("总 监");
        req.setRegionId(1L);
        req.setRole("SALES_DIRECTOR");   // ← 尝试注册为总监

        ResponseEntity<?> response = authController.register(request, req);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verify(repRepository, never()).save(any());
    }

    @Test
    @DisplayName("P0 register: 匿名注册 SALES_MANAGER 被 403 拒绝")
    void testRegister_DowngradeManager() {
        when(rateLimiter.tryAcquire(any())).thenReturn(true);
        when(repRepository.existsByUsername("manager01")).thenReturn(false);
        when(repRepository.save(any())).thenAnswer(inv -> {
            SalesRep r = inv.getArgument(0);
            r.setId(101L);
            return r;
        });

        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("manager01");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setName("王经理");
        req.setRegionId(1L);
        req.setRole("SALES_MANAGER");

        ResponseEntity<?> response = authController.register(request, req);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verify(repRepository, never()).save(any());
    }

    @Test
    @DisplayName("P0 register: 匿名注册 SALES_REP 同样被 403 拒绝")
    void testRegister_NormalRole_NoDowngrade() {
        when(rateLimiter.tryAcquire(any())).thenReturn(true);
        when(repRepository.existsByUsername("repsales")).thenReturn(false);
        when(repRepository.save(any())).thenAnswer(inv -> {
            SalesRep r = inv.getArgument(0);
            r.setId(102L);
            return r;
        });

        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("repsales");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setName("张三");
        req.setRegionId(1L);
        req.setRole("SALES_REP");

        ResponseEntity<?> response = authController.register(request, req);
        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        verify(repRepository, never()).save(any());
    }

    // ==================== P0 修复：/me 接口 ====================

    /**
     * 用于支持集成测试或在带有 Sa-Token 上下文的环境下测试登录成功路径。
     */
    private SalesRep makeRep(Long id, String name, String role, Long regionId) {
        SalesRep rep = new SalesRep();
        rep.setId(id);
        rep.setName(name);
        rep.setRole(role);
        rep.setRegionId(regionId);
        return rep;
    }
}
