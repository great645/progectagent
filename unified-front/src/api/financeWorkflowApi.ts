import request from './request';
import type { ApiResponse } from '@/types';

export const payrollApi = {
  overview: (month = '2026-11') => request.get<ApiResponse<any>>('/finance/payroll/overview', { params: { month } }),
  adjustments: () => request.get<ApiResponse<any[]>>('/finance/payroll/adjustments'),
  createAdjustment: (body: any) => request.post<ApiResponse<any>>('/finance/payroll/adjustments', body),
  financeApproveAdjustment: (id: number) => request.post<ApiResponse<any>>(`/finance/payroll/adjustments/${id}/finance-approve`),
  managementApproveAdjustment: (id: number) => request.post<ApiResponse<any>>(`/finance/payroll/adjustments/${id}/management-approve`),
  financeRejectAdjustment: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/payroll/adjustments/${id}/finance-reject`, { reason }),
  managementRejectAdjustment: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/payroll/adjustments/${id}/management-reject`, { reason }),
  candidates: () => request.get<ApiResponse<any[]>>('/finance/payroll/candidates'),
  createBatch: (month = '2026-11') => request.post<ApiResponse<any>>('/finance/payroll/batches', null, { params: { month } }),
  batches: () => request.get<ApiResponse<any[]>>('/finance/payroll/batches'),
  batch: (id: number) => request.get<ApiResponse<any>>(`/finance/payroll/batches/${id}`),
  submitBatch: (id: number) => request.post<ApiResponse<any>>(`/finance/payroll/batches/${id}/submit`),
  financeApproveBatch: (id: number) => request.post<ApiResponse<any>>(`/finance/payroll/batches/${id}/finance-approve`),
  financeRejectBatch: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/payroll/batches/${id}/finance-reject`, { reason }),
  dispatchBatch: (id: number) => request.post<ApiResponse<any>>(`/finance/payroll/batches/${id}/dispatch`),
};

export const bonusApi = {
  overview: (month = '2026-11', year = 2026) =>
    request.get<ApiResponse<any>>('/finance/bonus/overview', { params: { month, year } }),
  generateMonthly: (month = '2026-11') => request.post<ApiResponse<any>>('/finance/bonus/monthly/generate', null, { params: { month } }),
  pushMonthlyToPayroll: (month = '2026-11') =>
    request.post<ApiResponse<any>>('/finance/bonus/monthly/push-payroll', null, { params: { month } }),
  generateAnnual: (year = 2026) => request.post<ApiResponse<any>>('/finance/bonus/annual/generate', null, { params: { year } }),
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
  department: (month = '2026-11') =>
    request.get<ApiResponse<any[]>>('/finance/bonus/department', { params: { month } }),
  generateDepartment: (month = '2026-11') =>
    request.post<ApiResponse<any>>('/finance/bonus/department/generate', null, { params: { month } }),
  submitDepartment: (id: number) =>
    request.post<ApiResponse<any>>(`/finance/bonus/department/${id}/submit`),
  approveDepartment: (id: number, comment?: string) =>
    request.post<ApiResponse<any>>(`/finance/bonus/department/${id}/approve`, { comment }),
  rejectDepartment: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/bonus/department/${id}/reject`, { reason }),
  pushDepartmentPayroll: (month = '2026-11') =>
    request.post<ApiResponse<any>>('/finance/bonus/department/push-payroll', null, { params: { month } }),
};

export const budgetApi = {
  overview: (year = 2027) => request.get<ApiResponse<any>>('/finance/budget/overview', { params: { year } }),
  propose: (year = 2027) => request.post<ApiResponse<any>>('/finance/budget/proposals', null, { params: { year } }),
  detail: (id: number) => request.get<ApiResponse<any>>(`/finance/budget/proposals/${id}`),
  adjustAmount: (id: number, amount: number) =>
    request.put<ApiResponse<any>>(`/finance/budget/proposals/${id}/amount`, { amount }),
  approve: (id: number, stage: 'FINANCE' | 'MANAGEMENT' | 'SHAREHOLDER_CEO') =>
    request.post<ApiResponse<any>>(`/finance/budget/proposals/${id}/approve`, null, { params: { stage } }),
  reject: (id: number, reason?: string) =>
    request.post<ApiResponse<any>>(`/finance/budget/proposals/${id}/reject`, { reason }),
};

export const incomeStatementApi = {
  overview: (year = 2026) => request.get<ApiResponse<any>>('/finance/income-statement', { params: { year } }),
};
