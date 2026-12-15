export function homeForRole(role?: string | null): string {
  switch ((role || '').toUpperCase()) {
    case 'FINANCE':
      return '/finance';
    case 'SUPPLY_CHAIN':
      return '/supply-chain';
    case 'HR':
      return '/org';
    case 'DEPT_MANAGER':
      return '/approval-center';
    case 'SALES_MANAGER':
    case 'SALES_DIRECTOR':
      return '/sales-performance';
    case 'SALES_REP':
      return '/terminal-warning';
    case 'MEMBER':
      return '/oa';
    case 'MANAGEMENT':
      return '/approval-center';
    case 'ADMIN':
    default:
      return '/terminal-warning';
  }
}

export const TERMINAL_ROLES = ['ADMIN', 'MANAGEMENT', 'SUPPLY_CHAIN'];
export function isSalesRole(role?: string | null): boolean {
  return !!role && role.toUpperCase().startsWith('SALES_');
}
