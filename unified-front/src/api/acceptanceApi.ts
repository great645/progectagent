import request from './request';
import type { ApiResponse } from '@/types';

export const acceptanceApi = {
  overview: () => request.get<ApiResponse<any>>('/acceptance/overview'),
};
