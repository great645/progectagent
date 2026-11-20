export interface SalesUserInfo {
  userId?: number;
  username: string;
  displayName?: string;
  role: string;
  regionId?: number | null;
  repId?: number | null;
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
  conversationId?: string;
  title: string;
  createdAt: string;
  messages: SalesChatMessage[];
}
