import request from './request';
import type { ApiResponse } from '@/types';

export const auditApi = {
  logs: (limit = 200, businessKey = '') => request.get<ApiResponse<any[]>>('/audit/logs', { params: { limit, businessKey } }),
};
