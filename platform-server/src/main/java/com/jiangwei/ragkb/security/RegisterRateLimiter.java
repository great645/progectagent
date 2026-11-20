package com.jiangwei.ragkb.security;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * 注册接口限流器——按 IP 维度滑动窗口。
 *
 * 规则：5 分钟内最多 3 次注册尝试，超出后需等 5 分钟才能再试。
 * 演示项目使用内存存储，重启后状态清零。
 */
@Component
public class RegisterRateLimiter {

    private static final int MAX_ATTEMPTS = 3;
    private static final Duration WINDOW = Duration.ofMinutes(5);
    private static final Duration RETRY_AFTER = Duration.ofMinutes(5);

    private final ConcurrentHashMap<String, Deque<Instant>> records = new ConcurrentHashMap<>();

    /**
     * 尝试获取一次注册配额。
     *
     * @param clientIp 客户端 IP
     * @return true=允许，false=拒绝
     */
    public boolean tryAcquire(String clientIp) {
        if (clientIp == null || clientIp.isEmpty()) {
            return true;  // IP 为空时不限制（防御性）
        }
        Instant now = Instant.now();
        Instant cutoff = now.minus(WINDOW);

        Deque<Instant> attempts = records.computeIfAbsent(clientIp, k -> new ConcurrentLinkedDeque<>());

        synchronized (attempts) {
            // 清理窗口外的旧记录
            while (!attempts.isEmpty() && attempts.peekFirst().isBefore(cutoff)) {
                attempts.pollFirst();
            }
            if (attempts.size() >= MAX_ATTEMPTS) {
                return false;
            }
            attempts.addLast(now);
            return true;
        }
    }

    /**
     * 获取客户端需要等待多少秒后才能重试。
     */
    public long getRetryAfterSeconds(String clientIp) {
        Deque<Instant> attempts = records.get(clientIp);
        if (attempts == null || attempts.isEmpty()) {
            return 0;
        }
        synchronized (attempts) {
            Instant oldest = attempts.peekFirst();
            if (oldest == null) {
                return 0;
            }
            Instant unlockAt = oldest.plus(RETRY_AFTER);
            long seconds = Duration.between(Instant.now(), unlockAt).getSeconds();
            return Math.max(seconds, 1);
        }
    }
}
