import request from './request';
import type { ApiResponse } from '@/types';

export interface CustomerListParams {
  page?: number;
  size?: number;
  keyword?: string;
}

export interface OrderListParams {
  page?: number;
  size?: number;
  status?: string;
  customerId?: number | string;
}

/**
 * ToB 销售最小闭环：客户/信用/销售订单/状态机/退货。
 * 后端路径见 SalesTobController（/api/v1/sales）。
 */
export const salesTobApi = {
  handoffState: (id: number) => request.get<ApiResponse<any>>('/sales/customers/' + id + '/handoff'),
  handoff: (id: number, data: object) => request.post<ApiResponse<any>>('/sales/customers/' + id + '/handoff', data),
  representatives: (customerId?: number) =>
    request.get<ApiResponse<Array<{ id: number; name: string; region_name: string; employee_no?: string }>>>(
      '/sales/representatives', { params: { customerId } }),
  orderProducts: (keyword: string) =>
    request.get<ApiResponse<any[]>>('/sales/order-products', { params: { keyword } }),
  listCustomers: (params: CustomerListParams = {}) =>
    request.get<ApiResponse<any>>('/sales/customers', { params }),
  createCustomer: (body: any) =>
    request.post<ApiResponse<any>>('/sales/customers', body),
  updateCustomer: (id: number, body: any) =>
    request.put<ApiResponse<any>>(`/sales/customers/${id}`, body),
  credit: (id: number) =>
    request.get<ApiResponse<any>>(`/sales/customers/${id}/credit`),
  setCreditHold: (id: number, hold: boolean, reason?: string) =>
    request.post<ApiResponse<any>>(`/sales/customers/${id}/credit-hold`, { hold, reason }),
  holdCredit: (id: number, reason: string) =>
    request.post<ApiResponse<any>>(`/sales/customers/${id}/credit-hold`, { hold: true, reason }),
  releaseCredit: (id: number) =>
    request.post<ApiResponse<any>>(`/sales/customers/${id}/credit-hold`, { hold: false }),

  listOrders: (params: OrderListParams = {}) =>
    request.get<ApiResponse<any>>('/sales/orders', { params }),
  getOrder: (id: number) =>
    request.get<ApiResponse<any>>(`/sales/orders/${id}`),
  createOrder: (body: any, idempotencyKey?: string) =>
    request.post<ApiResponse<any>>('/sales/orders', body, {
      headers: idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : undefined,
    }),
  transitionOrder: (id: number, status: string, note?: string) =>
    request.post<ApiResponse<any>>(`/sales/orders/${id}/transition`, { status, note }),
  returnOrder: (id: number, body: any) =>
    request.post<ApiResponse<any>>(`/sales/orders/${id}/returns`, body),
  listReturns: (orderId?: number) =>
    request.get<ApiResponse<any>>('/sales/returns', { params: orderId ? { orderId } : undefined }),
};

export default salesTobApi;
