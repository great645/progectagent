import request from './request';
import type { ApiResponse } from '@/types';

export const enterpriseApi = {
  masterData: () => request.get<ApiResponse<any>>('/enterprise/master-data/summary'),
  customers: () => request.get<ApiResponse<any[]>>('/enterprise/master-data/customers'),
  suppliers: () => request.get<ApiResponse<any[]>>('/enterprise/master-data/suppliers'),
  warehouses: () => request.get<ApiResponse<any[]>>('/enterprise/master-data/warehouses'),
  departments: () => request.get<ApiResponse<any[]>>('/enterprise/master-data/departments'),

  financeOverview: () => request.get<ApiResponse<any>>('/enterprise/finance/overview'),
  invoices: () => request.get<ApiResponse<any[]>>('/enterprise/finance/invoices'),
  expenses: () => request.get<ApiResponse<any[]>>('/enterprise/finance/expenses'),

  supplyOverview: () => request.get<ApiResponse<any>>('/enterprise/supply-chain/overview'),
  inventory: () => request.get<ApiResponse<any[]>>('/enterprise/supply-chain/inventory'),
  purchaseOrders: () => request.get<ApiResponse<any[]>>('/enterprise/supply-chain/purchase-orders'),

  managementOverview: () => request.get<ApiResponse<any>>('/enterprise/management/overview'),
  approvals: () => request.get<ApiResponse<any[]>>('/enterprise/management/approvals'),
  decideApproval: (id: number, decision: 'APPROVED' | 'REJECTED') =>
    request.post<ApiResponse<void>>(`/enterprise/management/approvals/${id}/decision`, null, {
      params: { decision },
    }),

  salesOverview: (params?: { startDate?: string; endDate?: string }) =>
    request.get<ApiResponse<any>>('/enterprise/sales/overview', { params }),
};
