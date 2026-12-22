import request from './request';
import type { ApiResponse } from '@/types';

export const acceptanceApi = {
  recheck: (month:string) => request.post<ApiResponse<any>>('/acceptance/recheck',{}, {params:{month}}),
  overview: (receipt = '', month = '') => request.get<ApiResponse<any>>('/acceptance/overview', {params:{receipt,month}}),
};
