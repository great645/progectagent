package com.jiangwei.ragkb.security;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * 轻量级 BCrypt 工具类，委托 spring-security-crypto。
 * 演示项目同时被两个后端共用，方法签名保持稳定。
 */
public final class PasswordEncoder {

    private static final BCryptPasswordEncoder DELEGATE = new BCryptPasswordEncoder(10);

    private PasswordEncoder() {}

    public static String encode(String rawPassword) {
        if (rawPassword == null) {
            throw new IllegalArgumentException("password must not be null");
        }
        return DELEGATE.encode(rawPassword);
    }

    public static boolean matches(String rawPassword, String hashedPassword) {
        if (rawPassword == null || hashedPassword == null || hashedPassword.isEmpty()) {
            return false;
        }
        try {
            return DELEGATE.matches(rawPassword, hashedPassword);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
