import request from './request';
import type { ApiResponse } from '@/types';

export const oaApi = {
  requests: () => request.get<ApiResponse<any[]>>('/oa/requests'),
  create: (body: any) => request.post<ApiResponse<any>>('/oa/requests', body),
  approve: (id: number, decision: 'APPROVED' | 'REJECTED', comment = '') =>
    request.post<ApiResponse<any>>(`/oa/requests/${id}/approve`, { decision, comment }),
};
