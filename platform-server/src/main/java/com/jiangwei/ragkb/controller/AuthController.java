package com.jiangwei.ragkb.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.ragkb.dto.ApiResponse;
import com.jiangwei.ragkb.entity.SysUser;
import com.jiangwei.ragkb.repository.SysUserRepository;
import com.jiangwei.ragkb.security.PasswordEncoder;
import com.jiangwei.ragkb.security.RegisterRateLimiter;
import com.jiangwei.ragkb.security.RegistrationAuthorizationService;
import com.jiangwei.salesAgent.entity.SalesRep;
import com.jiangwei.salesAgent.repository.SalesRepRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 登录/注册接口。
 *
 * P0 安全修复：
 * - REG-2: 注册限流（RegisterRateLimiter），来源 IP 取真实 remoteAddr，不盲信 X-Forwarded-For；
 * - AUTH-1/2: 新增 /me 用于前端守卫主动验证；
 * - D10: 注册仅 HR/部门负责人/真实 P7+ 可操作，必须绑定在职员工；
 *   授权服务缺失时 fail-closed；注册不再自动登录新账号（保留操作人会话）；
 *   注册写审计；目标部门动态校验（去掉 TECH/ALL 硬编码白名单）。
 */
@RestController
@RequestMapping("/api/v1/auth")
@Slf4j
public class AuthController {

    @org.springframework.beans.factory.annotation.Value("${platform.demo.allow-login:false}")
    private boolean allowDemoLogin;

    private final SysUserRepository sysUserRepository;
    private final SalesRepRepository salesRepRepository;
    private final RegisterRateLimiter rateLimiter;
    private final RegistrationAuthorizationService registrationAuthorizationService;
    private final AuditLogService auditLogService;

    @Autowired
    public AuthController(SysUserRepository sysUserRepository,
                          SalesRepRepository salesRepRepository,
                          RegisterRateLimiter rateLimiter,
                          RegistrationAuthorizationService registrationAuthorizationService,
                          AuditLogService auditLogService) {
        this.sysUserRepository = sysUserRepository;
        this.salesRepRepository = salesRepRepository;
        this.rateLimiter = rateLimiter;
        this.registrationAuthorizationService = registrationAuthorizationService;
        this.auditLogService = auditLogService;
    }

    public AuthController(SysUserRepository sysUserRepository,
                          SalesRepRepository salesRepRepository,
                          RegisterRateLimiter rateLimiter,
                          RegistrationAuthorizationService registrationAuthorizationService) {
        this(sysUserRepository, salesRepRepository, rateLimiter, registrationAuthorizationService, null);
    }

    /** 兼容既有单元测试的手工构造（注册授权服务为 null 时按 fail-closed 处理）。 */
    public AuthController(SysUserRepository sysUserRepository,
                          SalesRepRepository salesRepRepository,
                          RegisterRateLimiter rateLimiter) {
        this(sysUserRepository, salesRepRepository, rateLimiter, null, null);
    }

    /**
     * 演示账号兼容（仅 demo 环境使用；生产账号应由 sys_user + 组织员工闭环管理）。
     * 保留以确保 admin/hr001/tech001 现有登录不被破坏。
     */
    private static final Map<String, UserProfile> DEMO_USERS = Map.of(
            "hr001",   new UserProfile(1001L, "HR",   "MEMBER"),
            "tech001", new UserProfile(1002L, "TECH", "MEMBER"),
            "admin",   new UserProfile(1003L, "ALL",  "ADMIN")
    );

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]{3,19}$");
    private static final Pattern PASSWORD_PATTERN = Pattern.compile("^(?=.*[A-Za-z])(?=.*\\d)[A-Za-z\\d@$!%*#?&._-]{8,32}$");
    private static final Pattern DEPARTMENT_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,20}$");

    @PostMapping("/login")
    public ApiResponse<Map<String, Object>> login(@RequestBody LoginRequest req) {
        if (req == null || req.getUsername() == null || req.getUsername().isBlank()
                || req.getPassword() == null) {
            return loginFailed(req == null ? null : req.getUsername(), "missing_credentials");
        }
        // 1) 平台用户（知识库 / 管理员）
        Optional<SysUser> sysOpt = sysUserRepository.findByUsername(req.getUsername());
        if (sysOpt.isPresent()) {
            SysUser u = sysOpt.get();
            if (!PasswordEncoder.matches(req.getPassword(), u.getPasswordHash())) {
                return loginFailed(req.getUsername(), "wrong_password");
            }
            // 销售角色统一走销售登录响应（需要 repId / regionId / displayName）
            if (u.getRole() != null && u.getRole().startsWith("SALES_")) {
                SalesRep rep = salesRepRepository.findById(u.getId())
                        .orElseThrow(() -> new IllegalStateException("销售用户档案缺失"));
                return buildSalesLoginResponse(rep);
            }
            return buildLoginResponse(u.getId(), u.getUsername(), u.getDepartmentId(), u.getRole());
        }

        // 2) 销售用户（与 sys_user 同一张表；保留兼容查询）
        Optional<SalesRep> repOpt = salesRepRepository.findByUsername(req.getUsername());
        if (repOpt.isPresent()) {
            SalesRep rep = repOpt.get();
            if (rep.getPasswordHash() == null
                    || !PasswordEncoder.matches(req.getPassword(), rep.getPasswordHash())) {
                return loginFailed(req.getUsername(), "wrong_password");
            }
            return buildSalesLoginResponse(rep);
        }

        // 3) 演示账号（demo 兼容）
        if (!allowDemoLogin) return loginFailed(req.getUsername(), "invalid_credentials");
        UserProfile profile = DEMO_USERS.get(req.getUsername());
        if (profile == null || !"demo123".equals(req.getPassword())) {
            return loginFailed(req.getUsername(), "invalid_credentials");
        }
        return buildLoginResponse(profile.userId(), req.getUsername(), profile.departmentId(), profile.role());
    }

    @PostMapping("/register")
    @Transactional
    public ApiResponse<Map<String, Object>> register(HttpServletRequest request, @RequestBody RegisterRequest req) {
        // fail-closed：授权服务缺失时关闭注册
        if (registrationAuthorizationService == null) {
            return ApiResponse.error(403, "注册授权服务不可用，注册已关闭");
        }
        if (req == null) {
            return ApiResponse.error(400, "请求体不能为空");
        }
        String permission = registrationAuthorizationService.check(req.getDepartmentId());
        if (permission != null) {
            audit("USER_REGISTER_DENIED", null, "注册被拒绝：" + permission);
            return ApiResponse.error(403, permission);
        }
        // 限流（按真实来源 IP，不信任可伪造的 X-Forwarded-For）
        String clientIp = getClientIp(request);
        if (!rateLimiter.tryAcquire(clientIp)) {
            log.warn("[Auth] 注册被限流：ip={}", clientIp);
            return ApiResponse.error(429, "注册过于频繁，请稍后再试");
        }

        // 1) 参数校验
        String validationError = validateRegisterRequest(req);
        if (validationError != null) {
            return ApiResponse.error(400, validationError);
        }

        // 2) 唯一性校验
        if (sysUserRepository.existsByUsername(req.getUsername())) {
            return ApiResponse.error(409, "该用户名已被使用");
        }

        // 3) 必须绑定在职员工（未绑定不允许注册）
        RegistrationAuthorizationService.EmployeeBinding binding = registrationAuthorizationService
                .validateEmployeeBinding(req.getEmployeeId(), req.getEmployeeNo(), req.getDepartmentId());
        if (binding.error() != null) {
            int code = binding.error().contains("已绑定") ? 409 : 400;
            return ApiResponse.error(code, binding.error());
        }

        // 4) 创建用户（RAG 端注册仅授予 MEMBER 角色）
        SysUser user = new SysUser();
        user.setUsername(req.getUsername());
        user.setDisplayName(binding.employeeName() == null || binding.employeeName().isBlank()
                ? req.getUsername() : binding.employeeName());
        user.setPasswordHash(PasswordEncoder.encode(req.getPassword()));
        user.setDepartmentId(req.getDepartmentId());
        user.setRole("MEMBER");
        SysUser saved = sysUserRepository.save(user);

        boolean bound = registrationAuthorizationService.bindEmployee(saved.getId(), binding.employeeId());
        if (!bound) {
            rollbackCurrentTransaction();
            return ApiResponse.error(409, "员工档案绑定失败（可能已被其他账号绑定），请刷新后重试");
        }

        audit("USER_REGISTER", saved.getId(),
                "注册账号 " + saved.getUsername() + " 并绑定员工 "
                        + binding.employeeId() + "（" + binding.employeeName() + "）");
        log.info("[Auth] 注册成功：username={}，userId={}，dept={}，employeeId={}",
                saved.getUsername(), saved.getId(), saved.getDepartmentId(), binding.employeeId());

        // 不自动登录新账号，保留操作人（HR/负责人）会话
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("userId", saved.getId());
        data.put("username", saved.getUsername());
        data.put("displayName", saved.getDisplayName());
        data.put("departmentId", saved.getDepartmentId());
        data.put("role", saved.getRole());
        data.put("employeeId", binding.employeeId());
        data.put("employeeName", binding.employeeName());
        return ApiResponse.ok(data);
    }

    @GetMapping("/me")
    public ApiResponse<Map<String, Object>> me() {
        if (!StpUtil.isLogin()) {
            return ApiResponse.error(401, "未登录");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("userId", StpUtil.getLoginId());
        data.put("username", StpUtil.getSession().get("username"));
        data.put("displayName", StpUtil.getSession().get("displayName"));
        data.put("departmentId", StpUtil.getSession().get("departmentId"));
        data.put("role", StpUtil.getSession().get("role"));
        data.put("permissions", WorkspacePermissions.forRole(String.valueOf(data.get("role"))));
        data.put("regionId", StpUtil.getSession().get("regionId"));
        data.put("repId", StpUtil.getSession().get("repId"));
        return ApiResponse.ok(data);
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout() {
        if (StpUtil.isLogin()) {
            Object userId = StpUtil.getSession().get("userId");
            Object username = StpUtil.getSession().get("username");
            Object role = StpUtil.getSession().get("role");
            if (auditLogService != null) {
                auditLogService.logAs(userId, username == null ? String.valueOf(userId) : String.valueOf(username),
                        role == null ? "UNKNOWN" : String.valueOf(role),
                        "LOGOUT", "auth", userId,
                        Map.of("message", "用户注销登录"));
            }
        }
        StpUtil.logout();
        return ApiResponse.ok(null);
    }

    private ApiResponse<Map<String, Object>> buildLoginResponse(Long userId, String username,
                                                                String departmentId, String role) {
        StpUtil.login(userId);
        StpUtil.getSession()
                .set("userId", userId)
                .set("departmentId", departmentId)
                .set("role", role)
                .set("username", username)
                .set("displayName", username);

        String token = StpUtil.getTokenValue();
        auditLoginSuccess(userId, username, role, "ragkb");
        log.info("[Auth] 登录成功：username={}，userId={}，dept={}",
                username, userId, departmentId);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("token", token);
        data.put("userId", userId);
        data.put("username", username);
        data.put("displayName", username);
        data.put("departmentId", departmentId);
        data.put("role", role);
        return ApiResponse.ok(data);
    }

    private ApiResponse<Map<String, Object>> buildSalesLoginResponse(SalesRep rep) {
        StpUtil.login(rep.getId());
        String username = rep.getUsername() != null ? rep.getUsername() : rep.getName();
        StpUtil.getSession()
                .set("userId", rep.getId())
                .set("username", username)
                .set("displayName", rep.getName())
                .set("role", rep.getRole())
                .set("regionId", rep.getRegionId())
                .set("repId", rep.getId())
                .set("pendingPromotion", rep.getPendingPromotion());

        String token = StpUtil.getTokenValue();
        auditLoginSuccess(rep.getId(), username, rep.getRole(), "ragkb-sales");
        log.info("[Auth] 销售登录成功：username={}，repId={}，role={}",
                username, rep.getId(), rep.getRole());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("token", token);
        data.put("userId", rep.getId());
        data.put("username", username);
        data.put("displayName", rep.getName());
        data.put("role", rep.getRole());
        data.put("regionId", rep.getRegionId());
        data.put("repId", rep.getId());
        return ApiResponse.ok(data);
    }

    private String validateRegisterRequest(RegisterRequest req) {
        if (req == null) return "请求体不能为空";
        if (req.getUsername() == null || !USERNAME_PATTERN.matcher(req.getUsername()).matches()) {
            return "用户名必须以字母开头，4-20位字母/数字/下划线";
        }
        if (req.getPassword() == null || !PASSWORD_PATTERN.matcher(req.getPassword()).matches()) {
            return "密码必须8-32位，且同时包含字母和数字";
        }
        if (req.getConfirmPassword() == null || !req.getConfirmPassword().equals(req.getPassword())) {
            return "两次输入的密码不一致";
        }
        if (req.getDepartmentId() == null || !DEPARTMENT_PATTERN.matcher(req.getDepartmentId()).matches()) {
            return "请选择正确的所属部门";
        }
        return null;
    }

    /**
     * 取真实来源 IP：只使用容器/连接的对端地址，忽略客户端可伪造的 X-Forwarded-For / X-Real-IP。
     * 如确需经反向代理，应在网关层覆盖 remoteAddr 或配置可信代理白名单后再解析转发头。
     */
    private String getClientIp(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String remote = request.getRemoteAddr();
        return remote == null || remote.isBlank() ? "unknown" : remote;
    }

    private void audit(String operation, Long resourceId, String message) {
        if (auditLogService != null) {
            auditLogService.log(operation, "sys_user", resourceId, message);
        }
    }

    private ApiResponse<Map<String, Object>> loginFailed(String username, String reason) {
        if (auditLogService != null) {
            String safeUsername = username == null ? "" : username.replaceAll("[\\r\\n]", "").substring(
                    0, Math.min(50, username.replaceAll("[\\r\\n]", "").length()));
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("message", "登录失败");
            detail.put("reason", reason);
            detail.put("username", safeUsername);
            detail.put("channel", "ragkb");
            auditLogService.logAs(null, safeUsername, "ANONYMOUS", "LOGIN_FAILED", "auth", null, detail);
        }
        return ApiResponse.error(401, "用户名或密码错误");
    }

    private void auditLoginSuccess(Long userId, String username, String role, String channel) {
        if (auditLogService != null) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("message", "登录成功");
            detail.put("channel", channel);
            detail.put("username", username);
            auditLogService.logAs(userId, username, role, "LOGIN_SUCCESS", "auth", userId, detail);
        }
    }

    private void rollbackCurrentTransaction() {
        try {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        } catch (Exception ignored) {
            // 单元测试无事务上下文时忽略
        }
    }

    @Data
    public static class LoginRequest {
        private String username;
        private String password;
    }

    @Data
    public static class RegisterRequest {
        private String username;
        private String password;
        private String confirmPassword;
        private String departmentId;
        private Long employeeId;
        private String employeeNo;
    }

    record UserProfile(Long userId, String departmentId, String role) {}
}
