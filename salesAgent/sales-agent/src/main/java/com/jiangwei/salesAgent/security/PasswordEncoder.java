package com.jiangwei.salesAgent.security;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * BCrypt 工具类（销售端）。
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
