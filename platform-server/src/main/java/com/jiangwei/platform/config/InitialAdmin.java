package com.jiangwei.platform.config;

import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.ragkb.security.PasswordEncoder;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@Component
@RequiredArgsConstructor
@Slf4j
public class InitialAdmin implements ApplicationRunner {
    private final JdbcTemplate jdbc;
    private final AuditLogService audit;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!"true".equals(System.getenv("PROJECTAGENT_INIT_ADMIN"))) return;
        String password = System.getenv("PROJECTAGENT_INITIAL_PASSWORD");
        if (password == null || password.strip().length() < 16 || password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new IllegalArgumentException("初始化密码需至少 16 个字符且不超过 72 字节");
        var created = jdbc.queryForList("""
            INSERT INTO public.sys_user(username,display_name,password_hash,department_id,role,pending_promotion,created_at,updated_at)
            SELECT 'admin','系统管理员',?,'ALL','ADMIN',false,now(),now()
            WHERE NOT EXISTS (SELECT FROM public.sys_user WHERE upper(role)='ADMIN' OR lower(username)='admin')
            ON CONFLICT DO NOTHING RETURNING id
            """,Long.class,PasswordEncoder.encode(password));
        if (created.isEmpty()) {
            log.warn("已存在管理员或同名账号，跳过初始化，未更改密码和权限");
            return;
        }
        audit.logStrictAs(null,"bootstrap","SYSTEM","INITIAL_ADMIN_CREATE","sys_user",created.getFirst(),
                Map.of("source","explicit-initialization"));
        log.info("首个管理员初始化完成，请移除初始化环境变量");
    }
}
