import request from './request';
import type { ApiResponse } from '@/types';

export const enterpriseApi = {
  rawTables: () => request.get<ApiResponse<any[]>>('/master-data/raw-tables'),
  rawTable: (key: string, params?: { limit?: number; offset?: number }) =>
    request.get<ApiResponse<any>>(`/master-data/raw/${key}`, { params }),
  terminalRecords: () => request.get<ApiResponse<any[]>>('/terminal-warning/records'),
  twoInvoiceList: () => request.get<ApiResponse<any[]>>('/terminal-warning/two-invoice'),
  reviewHistory: (id:number) => request.get<ApiResponse<any[]>>('/terminal-warning/two-invoice/'+id+'/history'),
  tickets: (warningId: number) =>
    request.get<ApiResponse<any[]>>('/terminal-warning/two-invoice/tickets', { params: { warningId } }),
  handleTicket: (id: number, action: 'transfer' | 'close', body: Record<string, string>) =>
    request.post<ApiResponse<any>>(`/terminal-warning/two-invoice/tickets/${id}/${action}`, body),
  reviewTwoInvoice: (id: number, body: any) =>
    request.post<ApiResponse<any>>(`/terminal-warning/two-invoice/${id}/review`, body),
  diagnoseTerminal: (id: number) =>
    request.post<ApiResponse<any>>(`/terminal-warning/${id}/diagnose`),
  uploadAttachment: (file: File) => {
    const form = new FormData();
    form.append('file', file);
    return request.post<ApiResponse<any>>('/chat/attachments', form, {
      headers: { 'Content-Type': 'multipart/form-data' },
    });
  },
};
