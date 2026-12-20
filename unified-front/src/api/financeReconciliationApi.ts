import request from './request';
import type { ApiResponse } from '@/types';

/**
 * 财务跨模块联动：AP（GRN→应付、三单匹配、特批、付款核销）、
 * 出库-发票批次关联、退货财务红冲/奖金追回。
 * 后端路径见 FinanceReconciliationController（/api/v1/finance）。
 */
export interface BatchOption {
  id: number;
  code: string;
  sales_order_id?: number;
  order_no?: string;
  linked_id?: number;
  business_date?: string;
  amount?: number;
}

export const financeReconciliationApi = {
  payables: (params?: { status?: string; matchStatus?: string }) =>
    request.get<ApiResponse<any[]>>('/finance/ap/payables', { params }),
  payable: (id: number) =>
    request.get<ApiResponse<any>>(`/finance/ap/payables/${id}`),
  syncFromGrn: (grnId?: number) =>
    request.post<ApiResponse<any>>('/finance/ap/sync-from-grn', null, {
      params: grnId ? { grnId } : undefined,
    }),
  matchPayable: (id: number, body: any) =>
    request.post<ApiResponse<any>>(`/finance/ap/payables/${id}/match`, body),
  overrideMatch: (id: number, reason: string) =>
    request.post<ApiResponse<any>>(`/finance/ap/payables/${id}/match/override`, { reason }),
  settlePayable: (id: number, body: any) =>
    request.post<ApiResponse<any>>(`/finance/ap/payables/${id}/settle`, body),

  batchOptions: (kind: 'delivery' | 'invoice', keyword: string) =>
    request.get<ApiResponse<BatchOption[]>>('/finance/batch-links/options', { params: { kind, keyword } }),
  coverage: () =>
    request.get<ApiResponse<any>>('/finance/batch-links/coverage'),
  syncBatchLinks: () =>
    request.post<ApiResponse<any>>('/finance/batch-links/sync'),
  linkBatch: (deliveryId: number, invoiceId: number) =>
    request.post<ApiResponse<any>>(`/finance/batch-links/${deliveryId}/invoice/${invoiceId}`),

  reverseReturn: (id: number, body?: any) =>
    request.post<ApiResponse<any>>(`/finance/returns/${id}/reversal`, body || {}),
  creditNotes: () =>
    request.get<ApiResponse<any[]>>('/finance/returns/credits'),
};

export default financeReconciliationApi;
