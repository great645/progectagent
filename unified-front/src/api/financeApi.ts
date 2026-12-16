import request from './request';
import type { ApiResponse } from '@/types';

export const financeApi = {
  /** month 省略时由后端 resolveMonth 取当前月/演示数据回退（返回 month + demoFallback） */
  overview: (month?: string) =>
    request.get<ApiResponse<any>>('/finance/overview', { params: month ? { month } : undefined }),
  approvePayroll: (id: number) => request.post<ApiResponse<any>>(`/finance/payroll-adjustments/${id}/approve`),
};

export const salesPerfApi = {
  /** month 省略时由后端 resolveMonth 取当前月/演示数据回退 */
  overview: (month?: string) =>
    request.get<ApiResponse<any>>('/sales-perf/overview', { params: month ? { month } : undefined }),
};
