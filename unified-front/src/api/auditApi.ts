import request from './request';
import type { ApiResponse } from '@/types';

export const auditApi = {
  logs: (limit = 200) => request.get<ApiResponse<any[]>>('/audit/logs', { params: { limit } }),
};
