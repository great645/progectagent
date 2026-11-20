package com.jiangwei.salesAgent.security;

import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 基于内存的注册限流器（P0 修复 REG-2）。
 *
 * 策略：同 IP 1 小时内最多 MAX_ATTEMPTS 次注册请求。
 *
 * 注意：此实现仅适用单实例演示项目。生产环境应替换为 Redis 滑动窗口。
 */
@Component("salesRegisterRateLimiter")
public class RegisterRateLimiter {

    private static final int MAX_ATTEMPTS = 5;
    private static final long WINDOW_MS = 3600_000L; // 1 小时

    private final ConcurrentHashMap<String, AtomicInteger> counter = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> firstAttemptTime = new ConcurrentHashMap<>();

    /**
     * 尝试获取一次注册许可。
     *
     * @return true = 允许，false = 已超出限制
     */
    public boolean tryAcquire(String clientIp) {
        if (clientIp == null || clientIp.isEmpty()) {
            clientIp = "unknown";
        }
        long now = System.currentTimeMillis();

        // 1) 滑动窗口起点
        firstAttemptTime.compute(clientIp, (k, v) -> {
            if (v == null || now - v > WINDOW_MS) {
                return now;
            }
            return v;
        });

        // 2) 计数器
        AtomicInteger c = counter.computeIfAbsent(clientIp, k -> new AtomicInteger(0));
        long firstTime = firstAttemptTime.get(clientIp);
        if (now - firstTime > WINDOW_MS) {
            c.set(0);
            firstAttemptTime.put(clientIp, now);
        }
        return c.incrementAndGet() <= MAX_ATTEMPTS;
    }

    /**
     * 距离限流窗口结束的秒数。
     */
    public long getRetryAfterSeconds(String clientIp) {
        if (clientIp == null) return 0;
        Long firstTime = firstAttemptTime.get(clientIp);
        if (firstTime == null) return 0;
        long elapsed = System.currentTimeMillis() - firstTime;
        return Math.max(0, (WINDOW_MS - elapsed) / 1000);
    }
}
