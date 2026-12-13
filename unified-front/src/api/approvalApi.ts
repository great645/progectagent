import request from './request';
import type { ApiResponse } from '@/types';

export const approvalApi = {
  pending: () => request.get<ApiResponse<any[]>>('/approvals/pending'),
  center: () => request.get<ApiResponse<any[]>>('/approvals/center'),
  act: (id: number, decision: 'APPROVED' | 'REJECTED', comment = '') =>
    request.post<ApiResponse<any>>(`/approvals/${id}/action`, { decision, comment }),
};
