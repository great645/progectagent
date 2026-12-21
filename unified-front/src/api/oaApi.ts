import request from './request';
import type { ApiResponse } from '@/types';

export function confirmedOa<T extends { data: ApiResponse<any> }>(response: T): T {
  const { code, data, message } = response.data;
  if (code !== 200 || !data?.id || !['PENDING', 'APPROVED', 'REJECTED'].includes(data.status)) {
    throw new Error(code !== 200 && message ? message : '未收到有效申请结果，请刷新核对');
  }
  return response;
}

export const oaApi = {
  requests: (scope?: 'my' | 'pending') => request.get<ApiResponse<any[]>>('/oa/requests', { params: { scope } }),
  create: (body: any) => request.post<ApiResponse<any>>('/oa/requests', body).then(confirmedOa),
  approve: (id: number, decision: 'APPROVED' | 'REJECTED', comment = '') =>
    request.post<ApiResponse<any>>(`/oa/requests/${id}/approve`, { decision, comment }).then(confirmedOa),
};
