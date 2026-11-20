package com.jiangwei.salesAgent.controller;

import cn.dev33.satoken.stp.StpUtil;
import com.jiangwei.salesAgent.entity.SalesRep;
import com.jiangwei.salesAgent.repository.SalesRepRepository;
import com.jiangwei.salesAgent.security.PasswordEncoder;
import com.jiangwei.salesAgent.security.RegisterRateLimiter;
import jakarta.servlet.http.HttpServletRequest;
import lombok.Data;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

@RestController("salesAuthController")
@RequestMapping("/auth")
public class AuthController {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-zA-Z][a-zA-Z0-9_]{3,19}$");
    private static final Pattern PASSWORD_PATTERN = Pattern.compile("^(?=.*[A-Za-z])(?=.*\\d)[A-Za-z\\d@$!%*#?&._-]{8,32}$");
    private static final Pattern NAME_PATTERN = Pattern.compile("^[\\u4e00-\\u9fa5a-zA-Z·\\s]{2,20}$");
    private static final String ROLE_REGEX = "SALES_REP|SALES_MANAGER|SALES_DIRECTOR";

    private final SalesRepRepository repRepository;
    private final RegisterRateLimiter rateLimiter;

    public AuthController(SalesRepRepository repRepository, RegisterRateLimiter rateLimiter) {
        this.repRepository = repRepository;
        this.rateLimiter = rateLimiter;
    }

    // ====== 原有 repId 登录（已添加密码校验） ======

    @Data
    public static class LoginRequest {
        private Long repId;
        private String password;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request) {
        if (request.getRepId() == null) {
            return ResponseEntity.badRequest().body("repId 不能为空");
        }
        Optional<SalesRep> repOpt = repRepository.findById(request.getRepId());
        if (repOpt.isEmpty()) {
            return ResponseEntity.badRequest().body("用户不存在");
        }
        SalesRep rep = repOpt.get();
        // 密码校验：有 passwordHash 的账号必须提供密码
        if (rep.getPasswordHash() != null && !rep.getPasswordHash().isEmpty()) {
            if (request.getPassword() == null || !PasswordEncoder.matches(request.getPassword(), rep.getPasswordHash())) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("密码错误");
            }
        }
        return issueToken(rep);
    }

    // ====== 新增：用户名+密码 注册（P0 修复：限流 + 角色审查） ======

    @Data
    public static class RegisterRequest {
        private String username;
        private String password;
        private String confirmPassword;
        private String name;
        private Long regionId;
        private String role;
    }

    @PostMapping("/register")
    @Transactional
    public ResponseEntity<?> register(HttpServletRequest request, @RequestBody RegisterRequest req) {
        // 0) 限流（P0 修复 REG-2）
        String clientIp = getClientIp(request);
        if (!rateLimiter.tryAcquire(clientIp)) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(rateLimiter.getRetryAfterSeconds(clientIp)))
                    .body("注册过于频繁，请稍后再试");
        }

        // 1) 参数校验
        String err = validateRegister(req);
        if (err != null) {
            return ResponseEntity.badRequest().body(err);
        }
        // 2) 唯一性校验
        if (repRepository.existsByUsername(req.getUsername())) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body("该用户名已被使用");
        }
        // 3) P0 修复 REG-1：服务端角色审查
        String requestedRole = req.getRole();
        boolean pendingPromotion = false;
        String downgradeReason = null;
        if ("SALES_DIRECTOR".equals(requestedRole) || "SALES_MANAGER".equals(requestedRole)) {
            requestedRole = "SALES_REP";
            pendingPromotion = true;
            downgradeReason = req.getRole();
        }

        // 4) 创建
        SalesRep rep = new SalesRep();
        rep.setName(req.getName());
        rep.setRegionId(req.getRegionId());
        rep.setRole(requestedRole);
        rep.setPendingPromotion(pendingPromotion);
        rep.setUsername(req.getUsername());
        rep.setPasswordHash(PasswordEncoder.encode(req.getPassword()));
        SalesRep saved = repRepository.save(rep);

        // 5) 自动登录 + 构造响应
        StpUtil.login(saved.getId());
        StpUtil.getSession()
                .set("username", saved.getName())
                .set("role",     saved.getRole())
                .set("regionId", saved.getRegionId())
                .set("repId",    saved.getId())
                .set("pendingPromotion", saved.getPendingPromotion());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("token", StpUtil.getTokenValue());
        body.put("username", saved.getName());
        body.put("role", saved.getRole());
        body.put("repId", saved.getId());
        if (downgradeReason != null) {
            body.put("warning", "您注册的角色 [" + downgradeReason + "] 需要管理员审核，已默认为销售代表");
        }
        return ResponseEntity.ok(body);
    }

    // ====== 新增：用户名+密码 登录 ======

    @Data
    public static class UsernameLoginRequest {
        private String username;
        private String password;
    }

    @PostMapping("/login-by-username")
    public ResponseEntity<?> loginByUsername(@RequestBody UsernameLoginRequest req) {
        if (req.getUsername() == null || req.getPassword() == null) {
            return ResponseEntity.badRequest().body("请求参数错误");
        }
        Optional<SalesRep> opt = repRepository.findByUsername(req.getUsername());
        if (opt.isEmpty() || opt.get().getPasswordHash() == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("用户名或密码错误");
        }
        SalesRep rep = opt.get();
        if (!PasswordEncoder.matches(req.getPassword(), rep.getPasswordHash())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("用户名或密码错误");
        }
        return issueToken(rep);
    }

    // ====== P0 修复 AUTH-1/2：新增 /me 用于前端守卫主动验证 ======

    @GetMapping("/me")
    public ResponseEntity<?> me() {
        if (!StpUtil.isLogin()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "未登录或登录已过期"));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("repId", StpUtil.getLoginIdAsLong());
        body.put("username", StpUtil.getSession().get("username"));
        body.put("role", StpUtil.getSession().get("role"));
        body.put("regionId", StpUtil.getSession().get("regionId"));
        return ResponseEntity.ok(body);
    }

    // ====== 登出 ======

    @PostMapping("/logout")
    public ResponseEntity<?> logout() {
        StpUtil.logout();
        return ResponseEntity.ok(Map.of("message", "已退出登录"));
    }

    // ====== 私有工具 ======

    private ResponseEntity<?> issueToken(SalesRep rep) {
        StpUtil.login(rep.getId());
        StpUtil.getSession()
                .set("username", rep.getName())
                .set("role",     rep.getRole())
                .set("regionId", rep.getRegionId())
                .set("repId",    rep.getId())
                .set("pendingPromotion", rep.getPendingPromotion());

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("token", StpUtil.getTokenValue());
        body.put("username", rep.getName());
        body.put("role", rep.getRole());
        body.put("repId", rep.getId());
        return ResponseEntity.ok(body);
    }

    private String validateRegister(RegisterRequest req) {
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
        if (req.getName() == null || !NAME_PATTERN.matcher(req.getName()).matches()) {
            return "姓名必须为2-20位中文/英文";
        }
        if (req.getRegionId() == null || req.getRegionId() <= 0) {
            return "请选择有效的大区";
        }
        if (req.getRole() == null || !req.getRole().matches(ROLE_REGEX)) {
            return "请选择有效的角色";
        }
        return null;
    }

    /**
     * 解析客户端真实 IP（兼容反向代理）。
     */
    private String getClientIp(HttpServletRequest request) {
        String ip = request.getHeader("X-Forwarded-For");
        if (ip != null && !ip.isEmpty() && !"unknown".equalsIgnoreCase(ip)) {
            // 多级代理时取第一个
            return ip.split(",")[0].trim();
        }
        ip = request.getHeader("X-Real-IP");
        if (ip != null && !ip.isEmpty() && !"unknown".equalsIgnoreCase(ip)) {
            return ip;
        }
        return request.getRemoteAddr();
    }
}
