import request from './request';
import type { ApiResponse } from '@/types';

export const supplyApi = {
  overview: () => request.get<ApiResponse<any>>('/sc/overview'),
  inventory: (expiringOnly = false) => request.get<ApiResponse<any[]>>('/sc/inventory', { params: { expiringOnly } }),
  allocateFefo: (orderId: number) => request.post<ApiResponse<any>>(`/sc/fefo/allocate/${orderId}`),
};
