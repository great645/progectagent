export interface SalesUserInfo {
  username: string;
  role: string;
}

export interface SalesRegisterRequest {
  username: string;
  password: string;
  confirmPassword: string;
  name: string;
  regionId: number;
  role: 'SALES_REP' | 'SALES_MANAGER' | 'SALES_DIRECTOR';
}

export interface SalesChatMessage {
  id: number;
  role: 'user' | 'assistant';
  content: string;
  chartOption: Record<string, unknown> | null;
  status: 'streaming' | 'done' | 'error';
}

export interface SalesChatSession {
  id: string;
  title: string;
  createdAt: string;
  messages: SalesChatMessage[];
}
