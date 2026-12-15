package com.jiangwei.platform.masterdata;

import com.jiangwei.platform.audit.AuditLogService;
import com.jiangwei.ragkb.exception.BizException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("RawTableService 权限测试")
class RawTableServiceTest {

    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private AuditLogService auditLogService;

    private RawTableService service() {
        return new RawTableService(jdbcTemplate, auditLogService);
    }

    @Test
    @DisplayName("P0: 销售/普通角色不可枚举和读取原始表")
    void testNonPrivilegedRoleDenied() {
        BizException ex1 = assertThrows(BizException.class,
                () -> service().listTables("SALES_REP"));
        assertEquals(403, ex1.getCode());
        BizException ex2 = assertThrows(BizException.class,
                () -> service().readTable("users", 10, 0, "MEMBER"));
        assertEquals(403, ex2.getCode());
        BizException ex3 = assertThrows(BizException.class,
                () -> service().readTable("users", 10, 0, null));
        assertEquals(403, ex3.getCode());
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    @DisplayName("P0: 财务角色只能读取财务表，不能读用户/员工表")
    void testFinanceRoleOnlyFinanceTables() {
        BizException ex1 = assertThrows(BizException.class,
                () -> service().readTable("drugs", 10, 0, "FINANCE"));
        assertEquals(403, ex1.getCode());
        BizException ex2 = assertThrows(BizException.class,
                () -> service().readTable("users", 10, 0, "FINANCE"));
        assertEquals(403, ex2.getCode());
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    @DisplayName("未知表返回 404")
    void testUnknownTable() {
        BizException ex = assertThrows(BizException.class,
                () -> service().readTable("not_exists", 10, 0, "ADMIN"));
        assertEquals(404, ex.getCode());
        verifyNoInteractions(jdbcTemplate);
    }

    @Test
    @DisplayName("角色空值不通过")
    void testNullRoleDenied() {
        BizException ex = assertThrows(BizException.class,
                () -> service().listTables(null));
        assertEquals(403, ex.getCode());
        verifyNoInteractions(jdbcTemplate);
    }
}
