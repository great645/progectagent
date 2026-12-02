import request from './request';
import type { ApiResponse } from '@/types';

export const enterpriseApi = {
  rawTables: () => request.get<ApiResponse<any[]>>('/master-data/raw-tables'),
  rawTable: (key: string, params?: { limit?: number; offset?: number }) =>
    request.get<ApiResponse<any>>(`/master-data/raw/${key}`, { params }),
};
