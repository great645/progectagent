import request from './request';
import type { ApiResponse } from '@/types';

export const orgApi = {
  overview: () => request.get<ApiResponse<any>>('/org/overview'),
  employees: (keyword?: string) => request.get<ApiResponse<any[]>>('/org/employees', { params: { keyword } }),
  accounts: (id: number) => request.get<ApiResponse<any[]>>(`/org/employees/${id}/accounts`),
  promotions: (id: number) => request.get<ApiResponse<any[]>>(`/org/employees/${id}/promotions`),
  createEmployee: (body: any) => request.post<ApiResponse<any>>('/org/employees', body),
  updateEmployee: (id: number, body: any) => request.put<ApiResponse<any>>(`/org/employees/${id}`, body),
};
