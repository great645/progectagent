import { describe, expect, it } from 'vitest';
import { homeForRole } from './roleHome';
import { allows, destinations, menuFor, rolesFor } from './navigation';

describe('角色入口、导航与路由权限一致', () => {
  it.each([
    ['ADMIN', '/terminal-warning'], ['MANAGEMENT', '/approval-center'],
    ['FINANCE', '/finance'], ['SUPPLY_CHAIN', '/supply-chain'], ['HR', '/org'],
    ['DEPT_MANAGER', '/approval-center'], ['MEMBER', '/oa'],
    ['SALES_REP', '/terminal-warning'], ['SALES_MANAGER', '/sales-performance'],
    ['SALES_DIRECTOR', '/sales-performance'],
  ])('%s 的默认首页可从导航进入', (role, path) => {
    expect(homeForRole(role)).toBe(path);
    expect(menuFor(role).some(item => item.path === path)).toBe(true);
    expect(allows(rolesFor(path), role.toLowerCase())).toBe(true);
  });
  it('后端许可只能缩小登录岗位菜单', () => {
    expect(menuFor('HR', '', ['/org', '/finance']).map(x => x.path)).toEqual(['/org']);
    expect(menuFor('ADMIN', '', [])).toEqual([]);
  });
  it('不展示动态占位符或无权访问的结果', () => {
    expect(menuFor('ADMIN').some(item => item.path.includes(':'))).toBe(false);
    expect(menuFor('MEMBER', '工资支付')).toEqual([]);
    expect(menuFor('HR', '审批链').map(item => item.path)).toContain('/approval-center');
    expect(menuFor('ADMIN','sku').map(item => item.path)).toContain('/terminal-sku');
    expect(menuFor('FINANCE', '终端预警').map(x => x.path)).toEqual(['/terminal-review']);
    expect(allows(rolesFor('/terminal-ranking'), 'FINANCE')).toBe(false);
    expect(menuFor('UNKNOWN')).toEqual([]);
    expect(rolesFor('/missing')).toEqual([]);
  });
  it('保留财务、管理层、销售和知识库的独立范围', () => {
    for (const path of ['/approval-center', '/finance/bonus']) {
      expect(allows(rolesFor(path), 'SALES_DIRECTOR')).toBe(true);
    }
    for (const role of ['HR', 'MEMBER', 'SALES_REP', 'DEPT_MANAGER', 'SUPPLY_CHAIN']) {
      expect(allows(rolesFor('/master-data'), role)).toBe(false);
    }
    expect(allows(rolesFor('/master-data'), 'FINANCE')).toBe(true);
    expect(allows(rolesFor('/finance/bonus'), 'SALES_MANAGER')).toBe(true);
    expect(allows(rolesFor('/finance/payroll-payments'), 'SALES_MANAGER')).toBe(false);
    expect(allows(rolesFor('/kb/:kbId/documents'), 'FINANCE')).toBe(false);
    expect(allows(rolesFor('/acceptance'), 'MANAGEMENT')).toBe(true);
    expect(allows(rolesFor('/acceptance'), 'HR')).toBe(false);
    expect(allows(rolesFor('/terminal-ranking'), 'SALES_REP')).toBe(true);
    expect(new Set(destinations.map(item => item.path)).size).toBe(30);
  });
});
