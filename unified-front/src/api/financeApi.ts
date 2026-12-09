import request from './request';
import type { ApiResponse } from '@/types';

export const financeApi = {
  overview: (month = '2026-11') => request.get<ApiResponse<any>>('/finance/overview', { params: { month } }),
};

export const salesPerfApi = {
  overview: (month = '2026-11') => request.get<ApiResponse<any>>('/sales-perf/overview', { params: { month } }),
};
