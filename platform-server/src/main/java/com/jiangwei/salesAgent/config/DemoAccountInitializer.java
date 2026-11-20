package com.jiangwei.salesAgent.config;

import com.jiangwei.salesAgent.entity.SalesRep;
import com.jiangwei.salesAgent.repository.SalesRepRepository;
import com.jiangwei.salesAgent.security.PasswordEncoder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 演示账号初始化器（启动时执行）。
 *
 * <p>目的：data.sql 中的预置销售员只设置了 name/email/role，
 * 没有 username 和 password_hash。为支持「账号+密码」双重登录校验，
 * 启动时扫描所有 username 为空的销售员，按 email 本地名（去邮箱后缀）生成
 * 演示账号 username，密码统一为 {@link #DEMO_PASSWORD}，BCrypt 加密后入库。</p>
 *
 * <p>幂等：重复启动不会重复改写已有 username/password_hash。
 * 不会影响真实注册用户（他们的 username 是注册时填写的）。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DemoAccountInitializer implements CommandLineRunner {

    /** 演示账号统一密码：demo123 */
    public static final String DEMO_PASSWORD = "demo123";

    private final SalesRepRepository repRepository;

    @Override
    @Transactional
    public void run(String... args) {
        List<SalesRep> all = repRepository.findAll();
        int updated = 0;
        for (SalesRep rep : all) {
            // 已设置 username 的视为「真实注册用户」，不动
            if (rep.getUsername() != null && !rep.getUsername().isEmpty()) {
                continue;
            }
            // 没有 email 的也无法推导 username，跳过
            if (rep.getEmail() == null || rep.getEmail().isEmpty()) {
                continue;
            }

            String username = deriveUsernameFromEmail(rep.getEmail());
            // 防止 email 本地名与已有用户冲突
            if (repRepository.existsByUsername(username)) {
                username = username + "_" + rep.getId();
            }

            rep.setUsername(username);
            rep.setPasswordHash(PasswordEncoder.encode(DEMO_PASSWORD));
            repRepository.save(rep);
            updated++;

            log.info("[DemoInit] 补齐 demo 账号：id={}, name={}, username={}, password={}",
                    rep.getId(), rep.getName(), username, DEMO_PASSWORD);
        }

        if (updated > 0) {
            log.info("[DemoInit] 共补齐 {} 个 demo 账号（演示密码统一为 '{}'）", updated, DEMO_PASSWORD);
        } else {
            log.info("[DemoInit] 无需补齐，所有销售员均已设置 username");
        }
    }

    /** 从 email 中截取 @ 之前的部分作为 username（如 liming@jiangwei.com → liming） */
    private String deriveUsernameFromEmail(String email) {
        int at = email.indexOf('@');
        if (at < 0) return email;
        return email.substring(0, at);
    }
}
