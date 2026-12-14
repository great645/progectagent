package com.jiangwei.ragkb.controller;

import cn.dev33.satoken.stp.StpUtil;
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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 登录/注册接口。
 *
 * P0 安全修复：
 * - REG-2: 注册限流（RegisterRateLimiter）
 * - AUTH-1/2: 新增 /me 用于前端守卫主动验证
 *
 * RAG 端角色固定为 MEMBER，无需 REG-1 角色审查。
 */
@RestController
@RequestMapping("/api/v1/auth")
@Slf4j
public class AuthController {

    private final SysUserRepository sysUserRepository;
    private final SalesRepRepository salesRepRepository;
    private final RegisterRateLimiter rateLimiter;
    private final RegistrationAuthorizationService registrationAuthorizationService;

    @org.springframework.beans.factory.annotation.Autowired
    public AuthController(SysUserRepository sysUserRepository,
                          SalesRepRepository salesRepRepository,
                          RegisterRateLimiter rateLimiter,
                          RegistrationAuthorizationService registrationAuthorizationService) {
        this.sysUserRepository = sysUserRepository;
        this.salesRepRepository = salesRepRepository;
        this.rateLimiter = rateLimiter;
        this.registrationAuthorizationService = registrationAuthorizationService;
    }

    /** 兼容既有单元测试的手工构造。 */
    public AuthController(SysUserRepository sysUserRepository,
                          SalesRepRepository salesRepRepository,
                          RegisterRateLimiter rateLimiter) {
        this(sysUserRepository, salesRepRepository, rateLimiter, null);
    }

    private static final Map<String, UserProfile> DEMO_USERS = Map.of(
            "hr001",   new UserProfile(1001L, "HR",   "MEMBER"),
            "tech001", new UserProfile(1002L, "TECH", "MEMBER"),
            "admin",   new UserProfile(1003L, "ALL",  "ADMIN")
    );

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]{3,19}$");
    private static final Pattern PASSWORD_PATTERN = Pattern.compile("^(?=.*[A-Za-z])(?=.*\\d)[A-Za-z\\d@$!%*#?&._-]{8,32}$");

    @PostMapping("/login")
    public ApiResponse<Map<String, Object>> login(@RequestBody LoginRequest req) {
        // 1) 平台用户（知识库 / 管理员）
        Optional<SysUser> sysOpt = sysUserRepository.findByUsername(req.getUsername());
        if (sysOpt.isPresent()) {
            SysUser u = sysOpt.get();
            if (!PasswordEncoder.matches(req.getPassword(), u.getPasswordHash())) {
                return ApiResponse.error(401, "用户名或密码错误");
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
                return ApiResponse.error(401, "用户名或密码错误");
            }
            return buildSalesLoginResponse(rep);
        }

        // 3) 演示账号
        UserProfile profile = DEMO_USERS.get(req.getUsername());
        if (profile == null || !"demo123".equals(req.getPassword())) {
            return ApiResponse.error(401, "用户名或密码错误");
        }
        return buildLoginResponse(profile.userId(), req.getUsername(), profile.departmentId(), profile.role());
    }

    @PostMapping("/register")
    @Transactional
    public ApiResponse<Map<String, Object>> register(HttpServletRequest request, @RequestBody RegisterRequest req) {
        if (registrationAuthorizationService != null) {
            String permission = registrationAuthorizationService.check(req.getDepartmentId());
            if (permission != null) {
                return ApiResponse.error(403, permission);
            }
        }
        // 0) 限流（P0 修复 REG-2）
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

        // 3) 创建用户
        SysUser user = new SysUser();
        user.setUsername(req.getUsername());
        user.setDisplayName(req.getUsername());
        user.setPasswordHash(PasswordEncoder.encode(req.getPassword()));
        user.setDepartmentId(req.getDepartmentId());
        // 🔒 RAG 端注册仅授予 MEMBER 角色，ADMIN 角色必须由预置或管理员 SQL 提权
        user.setRole("MEMBER");
        SysUser saved = sysUserRepository.save(user);

        log.info("[Auth] 注册成功：username={}，userId={}，dept={}",
                saved.getUsername(), saved.getId(), saved.getDepartmentId());

        return buildLoginResponse(saved.getId(), saved.getUsername(),
                saved.getDepartmentId(), saved.getRole());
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
        data.put("regionId", StpUtil.getSession().get("regionId"));
        data.put("repId", StpUtil.getSession().get("repId"));
        return ApiResponse.ok(data);
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout() {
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
        if (req.getDepartmentId() == null
                || !java.util.Set.of("HR", "TECH", "ALL", "FIN", "IT", "SCM", "SLS", "EXEC", "HQ",
                        "RND", "QA", "MKT", "ADMIN", "MFG", "WMS", "MED", "LEGAL", "PROC",
                        "SALES-EAST", "SALES-SOUTH", "SALES-NORTH", "SALES-SW")
                .contains(req.getDepartmentId())) {
            return "请选择正确的所属部门";
        }
        return null;
    }

    private String getClientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip != null && !ip.isEmpty() && !"unknown".equalsIgnoreCase(ip)) {
            return ip.split(",")[0].trim();
        }
        ip = request.getHeader("X-Real-IP");
        if (ip != null && !ip.isEmpty() && !"unknown".equalsIgnoreCase(ip)) {
            return ip;
        }
        return request.getRemoteAddr();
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
    }

    record UserProfile(Long userId, String departmentId, String role) {}
}
