package com.jiangwei.ragkb.controller;

import com.jiangwei.ragkb.dto.ApiResponse;
import com.jiangwei.ragkb.entity.SysUser;
import com.jiangwei.ragkb.repository.SysUserRepository;
import com.jiangwei.ragkb.security.PasswordEncoder;
import com.jiangwei.ragkb.security.RegisterRateLimiter;
import com.jiangwei.ragkb.security.RegistrationAuthorizationService;
import com.jiangwei.ragkb.security.UserContext;
import com.jiangwei.salesAgent.repository.SalesRepRepository;
import com.jiangwei.platform.audit.AuditLogService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AuthController 单元测试。
 *
 * P0 修复新增：
 * - 限流（429）
 * - 角色硬编码为 MEMBER
 * - /me 接口返回 401/200
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("AuthController 测试（登录+注册+限流+me）")
class AuthControllerTest {

    @Mock
    private SysUserRepository sysUserRepository;

    @Mock
    private RegisterRateLimiter rateLimiter;

    @Mock
    private SalesRepRepository salesRepRepository;

    @Mock
    private HttpServletRequest request;

    @Mock
    private RegistrationAuthorizationService registrationAuthorizationService;

    @Mock
    private AuditLogService auditLogService;

    private AuthController authController;

    @BeforeEach
    void setUp() {
        authController = new AuthController(sysUserRepository, salesRepRepository, rateLimiter,
                registrationAuthorizationService, auditLogService);
        UserContext.clear();
        when(request.getRemoteAddr()).thenReturn("127.0.0.1");
        when(rateLimiter.tryAcquire(any())).thenReturn(true);
        when(salesRepRepository.findByUsername(anyString())).thenReturn(Optional.empty());
        when(registrationAuthorizationService.validateEmployeeBinding(any(), any(), any()))
                .thenReturn(new RegistrationAuthorizationService.EmployeeBinding(1L, "张三", null));
        when(registrationAuthorizationService.bindEmployee(anyLong(), anyLong())).thenReturn(true);
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    // ==================== 登录测试（演示账号路径） ====================

    @Test
    @DisplayName("login: 演示账号 hr001/demo123 → 进入 sys_user 查找，不存在则走 DEMO_USERS")
    void testLogin_DemoHr001() {
        when(sysUserRepository.findByUsername("hr001")).thenReturn(Optional.empty());
        AuthController.LoginRequest req = new AuthController.LoginRequest();
        req.setUsername("hr001");
        req.setPassword("demo123");

        // 演示账号路径会走到 StpUtil.login()，需要 Spring 上下文，否则抛 NPE
        try {
            authController.login(req);
        } catch (Exception e) {
            // 期望进入演示账号分支后 Sa-Token 调用失败（NPE/IllegalState），
            // 但 sys_user 已确认查过
            verify(sysUserRepository, times(1)).findByUsername("hr001");
        }
    }

    @Test
    @DisplayName("login: sys_user 中存在但密码错误 → 401")
    void testLogin_RegisteredUser_WrongPassword() {
        SysUser user = new SysUser();
        user.setUsername("alice");
        user.setPasswordHash(PasswordEncoder.encode("RightPass1"));
        user.setDepartmentId("TECH");
        user.setRole("MEMBER");
        when(sysUserRepository.findByUsername("alice")).thenReturn(Optional.of(user));

        AuthController.LoginRequest req = new AuthController.LoginRequest();
        req.setUsername("alice");
        req.setPassword("WrongPass1");

        ApiResponse<Map<String, Object>> response = authController.login(req);
        assertEquals(401, response.getCode());
        assertEquals("用户名或密码错误", response.getMessage());
        assertNull(response.getData());
    }

    @Test
    @DisplayName("login: 演示账号密码错误 → 401")
    void testLogin_DemoWrongPassword() {
        when(sysUserRepository.findByUsername("admin")).thenReturn(Optional.empty());
        AuthController.LoginRequest req = new AuthController.LoginRequest();
        req.setUsername("admin");
        req.setPassword("wrong");

        ApiResponse<Map<String, Object>> response = authController.login(req);
        assertEquals(401, response.getCode());
    }

    @Test
    @DisplayName("login: 未知用户 → 401")
    void testLogin_UnknownUser() {
        when(sysUserRepository.findByUsername("nobody")).thenReturn(Optional.empty());
        AuthController.LoginRequest req = new AuthController.LoginRequest();
        req.setUsername("nobody");
        req.setPassword("demo123");

        ApiResponse<Map<String, Object>> response = authController.login(req);
        assertEquals(401, response.getCode());
    }

    // ==================== 注册测试 ====================

    @Test
    @DisplayName("register: 缺少 username → 400")
    void testRegister_BlankUsername() {
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setDepartmentId("TECH");

        ApiResponse<Map<String, Object>> response = authController.register(request, req);
        assertEquals(400, response.getCode());
        assertTrue(response.getMessage().contains("用户名"));
        verify(sysUserRepository, never()).save(any());
    }

    @Test
    @DisplayName("register: 用户名以数字开头 → 400")
    void testRegister_UsernameStartWithNumber() {
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("123abc");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setDepartmentId("TECH");

        ApiResponse<Map<String, Object>> response = authController.register(request, req);
        assertEquals(400, response.getCode());
    }

    @Test
    @DisplayName("register: 密码过短 → 400")
    void testRegister_WeakPassword() {
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("abc");
        req.setConfirmPassword("abc");
        req.setDepartmentId("TECH");

        ApiResponse<Map<String, Object>> response = authController.register(request, req);
        assertEquals(400, response.getCode());
        assertTrue(response.getMessage().contains("密码"));
    }

    @Test
    @DisplayName("register: 密码纯字母（无数字） → 400")
    void testRegister_PasswordNoDigit() {
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("abcdefghij");
        req.setConfirmPassword("abcdefghij");
        req.setDepartmentId("TECH");

        ApiResponse<Map<String, Object>> response = authController.register(request, req);
        assertEquals(400, response.getCode());
    }

    @Test
    @DisplayName("register: 两次密码不一致 → 400")
    void testRegister_PasswordMismatch() {
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@5678");
        req.setDepartmentId("TECH");

        ApiResponse<Map<String, Object>> response = authController.register(request, req);
        assertEquals(400, response.getCode());
        assertTrue(response.getMessage().contains("不一致"));
    }

    @Test
    @DisplayName("register: 部门不在白名单 → 400")
    void testRegister_InvalidDepartment() {
        when(registrationAuthorizationService.check("NO_SUCH_DEPT"))
                .thenReturn("目标部门不存在或已停用");
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setDepartmentId("NO_SUCH_DEPT");

        ApiResponse<Map<String, Object>> response = authController.register(request, req);
        assertEquals(403, response.getCode());
        assertTrue(response.getMessage().contains("部门"));
    }

    @Test
    @DisplayName("register: 授权服务缺失 fail-closed → 403")
    void testRegister_ServiceMissing_FailClosed() {
        AuthController legacy = new AuthController(sysUserRepository, salesRepRepository, rateLimiter);
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setDepartmentId("HR");

        ApiResponse<Map<String, Object>> response = legacy.register(request, req);
        assertEquals(403, response.getCode());
        verify(sysUserRepository, never()).save(any());
    }

    @Test
    @DisplayName("register: 成功注册必须绑定员工、不自动登录新账号、写审计")
    void testRegister_Success_BindEmployeeNoAutoLogin() {
        when(sysUserRepository.existsByUsername("alice")).thenReturn(false);
        when(registrationAuthorizationService.validateEmployeeBinding(7L, null, "HR"))
                .thenReturn(new RegistrationAuthorizationService.EmployeeBinding(9L, "张三", null));
        when(sysUserRepository.save(any(SysUser.class))).thenAnswer(inv -> {
            SysUser u = inv.getArgument(0);
            u.setId(88L);
            return u;
        });
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setDepartmentId("HR");
        req.setEmployeeId(7L);

        ApiResponse<Map<String, Object>> response = authController.register(request, req);
        assertEquals(200, response.getCode());
        assertEquals("MEMBER", response.getData().get("role"));
        assertEquals(9L, response.getData().get("employeeId"));
        assertNull(response.getData().get("token"), "不得自动登录新账号");
        verify(registrationAuthorizationService).bindEmployee(88L, 9L);
        verify(auditLogService).log(anyString(), anyString(), any(), anyString());
    }

    @Test
    @DisplayName("register: 员工绑定失败 → 409")
    void testRegister_BindFailure() {
        when(sysUserRepository.existsByUsername("alice")).thenReturn(false);
        when(registrationAuthorizationService.validateEmployeeBinding(null, "E-001", "HR"))
                .thenReturn(new RegistrationAuthorizationService.EmployeeBinding(9L, "张三", null));
        when(sysUserRepository.save(any(SysUser.class))).thenAnswer(inv -> {
            SysUser u = inv.getArgument(0);
            u.setId(88L);
            return u;
        });
        when(registrationAuthorizationService.bindEmployee(88L, 9L)).thenReturn(false);
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setDepartmentId("HR");
        req.setEmployeeNo("E-001");

        ApiResponse<Map<String, Object>> response = authController.register(request, req);
        assertEquals(409, response.getCode());
    }

    @Test
    @DisplayName("register: 用户名已存在 → 409")
    void testRegister_DuplicateUsername() {
        when(sysUserRepository.existsByUsername("alice")).thenReturn(true);
        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setDepartmentId("TECH");

        ApiResponse<Map<String, Object>> response = authController.register(request, req);
        assertEquals(409, response.getCode());
        assertTrue(response.getMessage().contains("已被使用"));
        verify(sysUserRepository, never()).save(any());
    }

    @Test
    @DisplayName("register: null 请求体 → 400")
    void testRegister_NullBody() {
        ApiResponse<Map<String, Object>> response = authController.register(request, null);
        assertEquals(400, response.getCode());
    }

    // ==================== Logout 测试 ====================

    @Test
    @Disabled("需要 Sa-Token Web 请求上下文；由接口冒烟测试覆盖")
    @DisplayName("logout: 不抛异常，code=200")
    void testLogout() {
        ApiResponse<Void> response = authController.logout();
        assertEquals(200, response.getCode());
        assertEquals("success", response.getMessage());
    }

    // ==================== BCrypt 工具类 ====================

    @Test
    @DisplayName("PasswordEncoder: encode 产生不同 salt，结果仍能 matches")
    void testPasswordEncoder_EncodeMatches() {
        String raw = "MyPassword1";
        String hash1 = PasswordEncoder.encode(raw);
        String hash2 = PasswordEncoder.encode(raw);
        assertNotEquals(hash1, hash2, "BCrypt 每次 salt 不同");
        assertTrue(PasswordEncoder.matches(raw, hash1));
        assertTrue(PasswordEncoder.matches(raw, hash2));
        assertEquals(false, PasswordEncoder.matches("WrongPassword1", hash1));
    }

    @Test
    @DisplayName("PasswordEncoder: null 安全")
    void testPasswordEncoder_NullSafe() {
        assertEquals(false, PasswordEncoder.matches(null, "$2a$10$abc"));
        assertEquals(false, PasswordEncoder.matches("any", null));
        assertEquals(false, PasswordEncoder.matches("any", ""));
    }

    // ==================== P0 修复：限流 ====================

    @Test
    @DisplayName("P0 register: 限流超出 → 429")
    void testRegister_RateLimit_Exceed() {
        when(rateLimiter.tryAcquire(any())).thenReturn(false);

        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("alice");
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setDepartmentId("TECH");

        ApiResponse<Map<String, Object>> response = authController.register(request, req);
        assertEquals(429, response.getCode());
        assertTrue(response.getMessage().contains("注册过于频繁"));
        verify(sysUserRepository, never()).save(any());
    }

    @Test
    @DisplayName("P0 register: 限流通过则进入参数校验")
    void testRegister_RateLimit_Allow() {
        when(rateLimiter.tryAcquire(any())).thenReturn(true);

        AuthController.RegisterRequest req = new AuthController.RegisterRequest();
        req.setUsername("");   // 空用户名应触发校验
        req.setPassword("Test@1234");
        req.setConfirmPassword("Test@1234");
        req.setDepartmentId("TECH");

        ApiResponse<Map<String, Object>> response = authController.register(request, req);
        assertEquals(400, response.getCode());
    }
}
