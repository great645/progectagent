import type { PayrollLine } from '@/utils/payrollReview';
import request from './request';
import type { ApiResponse } from '@/types';

const monthParams = (month?: string) => (month ? { month } : undefined);

export const payrollApi = {
  overview: (month?: string) =>
    request.get<ApiResponse<any>>('/finance/payroll/overview', { params: monthParams(month) }),
  adjustments: (month?: string) =>
    request.get<ApiResponse<any[]>>('/finance/payroll/adjustments', { params: monthParams(month) }),
  createAdjustment: (body: any) => request.post<ApiResponse<any>>('/finance/payroll/adjustments', body),
  submitAdjustment: (id: number) => request.post<ApiResponse<any>>(`/finance/payroll/adjustments/${id}/submit`),
  // 直属上级 → 部门主管 → 财务主管 新审批链
  directApproveAdjustment: (id: number, comment?: string) =>
    request.post<ApiResponse<any>>(
      `/finance/payroll/adjustments/${id}/direct-approve`,
      comment ? { comment } : undefined,
    ),
  directRejectAdjustment: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/payroll/adjustments/${id}/direct-reject`, { reason }),
  deptApproveAdjustment: (id: number, comment?: string) =>
    request.post<ApiResponse<any>>(
      `/finance/payroll/adjustments/${id}/dept-approve`,
      comment ? { comment } : undefined,
    ),
  deptRejectAdjustment: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/payroll/adjustments/${id}/dept-reject`, { reason }),
  // 兼容既有财务 / 管理层节点
  financeApproveAdjustment: (id: number) => request.post<ApiResponse<any>>(`/finance/payroll/adjustments/${id}/finance-approve`),
  managementApproveAdjustment: (id: number) => request.post<ApiResponse<any>>(`/finance/payroll/adjustments/${id}/management-approve`),
  financeRejectAdjustment: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/payroll/adjustments/${id}/finance-reject`, { reason }),
  managementRejectAdjustment: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/payroll/adjustments/${id}/management-reject`, { reason }),
  cancelAdjustment: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/payroll/adjustments/${id}/cancel`, { reason }),
  candidates: (month?: string) =>
    request.get<ApiResponse<any[]>>('/finance/payroll/candidates', { params: monthParams(month) }),
  createBatch: (month: string, lines: PayrollLine[]) =>
    request.post<ApiResponse<any>>('/finance/payroll/batches', lines, { params: monthParams(month) }),
  batches: () => request.get<ApiResponse<any[]>>('/finance/payroll/batches'),
  batch: (id: number) => request.get<ApiResponse<any>>(`/finance/payroll/batches/${id}`),
  submitBatch: (id: number, lines: PayrollLine[]) => request.post<ApiResponse<any>>(`/finance/payroll/batches/${id}/submit`, lines),
  financeApproveBatch: (id: number) => request.post<ApiResponse<any>>(`/finance/payroll/batches/${id}/finance-approve`),
  financeRejectBatch: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/payroll/batches/${id}/finance-reject`, { reason }),
  dispatchBatch: (id: number) => request.post<ApiResponse<any>>(`/finance/payroll/batches/${id}/dispatch`),
  markBatchPaid: (id: number, reference: string, amount: string) => request.post<ApiResponse<any>>(`/finance/payroll/batches/${id}/mark-paid`, { reference, amount }),
  failBatch: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/payroll/batches/${id}/fail`, { reason }),
  cancelBatch: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/payroll/batches/${id}/cancel`, { reason }),
  // 后端独立排期端点；页面优先读取 overview.schedule，端点缺失时作为兼容备用
  paymentSchedule: (month?: string) =>
    request.get<ApiResponse<any>>('/finance/payroll/payment-schedule', { params: monthParams(month) }),
  schedule: (month?: string) =>
    request.get<ApiResponse<any>>('/finance/payroll/payment-schedule', { params: monthParams(month) }),
};

export const bonusApi = {
  overview: (month?: string, year?: number) =>
    request.get<ApiResponse<any>>('/finance/bonus/overview', {
      params: { ...(month ? { month } : {}), ...(year ? { year } : {}) },
    }),
  generateMonthly: (month?: string) =>
    request.post<ApiResponse<any>>('/finance/bonus/monthly/generate', null, { params: monthParams(month) }),
  pushMonthlyToPayroll: (month?: string) =>
    request.post<ApiResponse<any>>('/finance/bonus/monthly/push-payroll', null, { params: monthParams(month) }),
  generateAnnual: (year?: number) =>
    request.post<ApiResponse<any>>('/finance/bonus/annual/generate', null, { params: year ? { year } : undefined }),
  createRating: (body: any) => request.post<ApiResponse<any>>('/finance/bonus/ratings', body),
  deptApproveRating: (id: number) => request.post<ApiResponse<any>>(`/finance/bonus/ratings/${id}/dept-approve`),
  financeApproveRating: (id: number) => request.post<ApiResponse<any>>(`/finance/bonus/ratings/${id}/finance-approve`),
  rejectRating: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/bonus/ratings/${id}/reject`, { reason }),
  deptApproveAnnual: (id: number) => request.post<ApiResponse<any>>(`/finance/bonus/annual/${id}/dept-approve`),
  financeApproveAnnual: (id: number) => request.post<ApiResponse<any>>(`/finance/bonus/annual/${id}/finance-approve`),
  managementApproveAnnual: (id: number) => request.post<ApiResponse<any>>(`/finance/bonus/annual/${id}/management-approve`),
  rejectAnnual: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/bonus/annual/${id}/reject`, { reason }),
  department: (month?: string) =>
    request.get<ApiResponse<any[]>>('/finance/bonus/department', { params: monthParams(month) }),
  generateDepartment: (month?: string) =>
    request.post<ApiResponse<any>>('/finance/bonus/department/generate', null, { params: monthParams(month) }),
  submitDepartment: (id: number) =>
    request.post<ApiResponse<any>>(`/finance/bonus/department/${id}/submit`),
  approveDepartment: (id: number, comment?: string) =>
    request.post<ApiResponse<any>>(`/finance/bonus/department/${id}/approve`, { comment }),
  rejectDepartment: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/bonus/department/${id}/reject`, { reason }),
  pushDepartmentPayroll: (month?: string) =>
    request.post<ApiResponse<any>>('/finance/bonus/department/push-payroll', null, { params: monthParams(month) }),
};

/** 费用审批（财务节点）；ApprovalCenter 的 EXPENSE 事件调用这里。 */
export const financeExpenseApi = {
  expenses: (month?: string) =>
    request.get<ApiResponse<any[]>>('/finance/expenses', { params: monthParams(month) }),
  list: (month?: string) =>
    request.get<ApiResponse<any[]>>('/finance/expenses', { params: monthParams(month) }),
  approve: (id: number, comment?: string) =>
    request.post<ApiResponse<any>>(`/finance/expenses/${id}/approve`, { comment: comment ?? '' }),
  reject: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/expenses/${id}/reject`, { reason: reason ?? '' }),
};

export const budgetApi = {
  overview: (year?: number) =>
    request.get<ApiResponse<any>>('/finance/budget/overview', { params: year ? { year } : undefined }),
  propose: (year?: number) =>
    request.post<ApiResponse<any>>('/finance/budget/proposals', null, { params: year ? { year } : undefined }),
  detail: (id: number) => request.get<ApiResponse<any>>(`/finance/budget/proposals/${id}`),
  adjustAmount: (id: number, amount: number) =>
    request.put<ApiResponse<any>>(`/finance/budget/proposals/${id}/amount`, { amount }),
  approve: (id: number, stage: 'FINANCE' | 'MANAGEMENT' | 'SHAREHOLDER_CEO', comment?: string) =>
    request.post<ApiResponse<any>>(
      `/finance/budget/proposals/${id}/approve`,
      comment ? { comment } : undefined,
      { params: { stage } },
    ),
  reject: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/budget/proposals/${id}/reject`, { reason }),
};

export const incomeStatementApi = {
  overview: (year?: number) =>
    request.get<ApiResponse<any>>('/finance/income-statement', { params: year ? { year } : undefined }),
};
