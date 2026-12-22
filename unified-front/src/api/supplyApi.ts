import request from './request';
import type { ApiResponse } from '@/types';

export const supplyApi = {
  procurementOptions: () => request.get<ApiResponse<any>>('/sc/procurement-options'),
  purchase: (id: number) => request.get<ApiResponse<any>>(`/sc/purchase-orders/${id}`),
  createPurchase: (body: object) => request.post<ApiResponse<any>>('/sc/purchase-orders', body),
  approvePurchase: (id: number) => request.post<ApiResponse<any>>(`/sc/purchase-orders/${id}/approve`, {}),
  receipt: (id: number) => request.get<ApiResponse<any>>(`/sc/inbound-receipts/${id}`),
  receive: (body: object) => request.post<ApiResponse<any>>('/sc/inbound-receipts', body),
  release: (id: number) => request.post<ApiResponse<any>>(`/sc/inbound-receipts/${id}/release`),
  rejectReceipt: (id: number, reason: string) =>
    request.post<ApiResponse<any>>(`/sc/inbound-receipts/${id}/reject`, null, { params: { reason } }),
  dispatchable: () => request.get<ApiResponse<any[]>>('/sc/fefo/orders'),
  returns: () => request.get<ApiResponse<any[]>>('/sc/returns'),
  handleReturn: (id: number, action: 'quarantine'|'inspect'|'dispose', body: object) =>
    request.post<ApiResponse<any>>(`/sc/returns/${id}/${action}`, body),
  overview: () => request.get<ApiResponse<any>>('/sc/overview'),
  inventory: (expiringOnly = false) => request.get<ApiResponse<any[]>>('/sc/inventory', { params: { expiringOnly } }),
  recall: (id: number) => request.get<ApiResponse<any>>('/sc/recalls/' + id),
  trace: (batchNo: string) => request.get<ApiResponse<any>>(`/sc/trace/${encodeURIComponent(batchNo)}`),
  acknowledgeAlert: (id: number) => request.post<ApiResponse<any>>(`/sc/inventory-alerts/${id}/ack`),
  allocateFefo: (orderId: number) => request.post<ApiResponse<any>>(`/sc/fefo/allocate/${orderId}`),
};
