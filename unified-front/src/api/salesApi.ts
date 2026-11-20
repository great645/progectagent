import axios from 'axios';
import { message } from 'antd';
import type { SalesRegisterRequest } from '@/types/sales';

const salesRequest = axios.create({
  baseURL: '/',
  timeout: 60000,
  headers: { 'Content-Type': 'application/json' },
});

salesRequest.interceptors.request.use((config) => {
  // 统一后端：与知识库共用同一个 token
  const token = localStorage.getItem('token');
  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

// 🔒 P0 修复：401 重定向去重
let isSalesRedirecting = false;

salesRequest.interceptors.response.use(
  (response) => response,
  (error) => {
    const status = error.response?.status;
    if (status === 401) {
      if (!isSalesRedirecting) {
        isSalesRedirecting = true;
        // 先读取用户名再清除，用于清理该用户的聊天历史
        let chatKeyToRemove: string | null = null;
        try {
          const raw = localStorage.getItem('sales-user');
          const user = raw && raw !== 'undefined' ? JSON.parse(raw) : null;
          if (user?.username) chatKeyToRemove = `sales-chat-sessions:${user.username}`;
        } catch {}
        localStorage.removeItem('token');
        localStorage.removeItem('user');
        localStorage.removeItem('sa-token');
        localStorage.removeItem('sales-user');
        if (chatKeyToRemove) localStorage.removeItem(chatKeyToRemove);
        window.location.href = '/login';
        setTimeout(() => { isSalesRedirecting = false; }, 3000);
      }
    } else if (error.response?.data) {
      const msg = typeof error.response.data === 'string'
        ? error.response.data
        : error.response.data.message;
      if (msg) message.error(msg);
    } else {
      message.error('请求失败');
    }
    return Promise.reject(error);
  },
);

export const salesAuthApi = {
  login: (data: { username: string; password: string }) =>
    salesRequest.post<{ code: number; message: string; data: UnifiedLoginData }>(
      '/api/v1/auth/login',
      data,
    ),
  loginByUsername: (data: { username: string; password: string }) =>
    salesRequest.post<{ code: number; message: string; data: UnifiedLoginData }>(
      '/api/v1/auth/login',
      data,
    ),
  register: (data: SalesRegisterRequest) =>
    salesRequest.post<{ token: string; username: string; role: string; repId: number; warning?: string }>(
      '/auth/register',
      data,
    ),
  me: () =>
    salesRequest.get<{ code: number; message: string; data: UnifiedLoginData }>(
      '/api/v1/auth/me',
    ),
  logout: () =>
    salesRequest.post('/api/v1/auth/logout'),
};

export interface UnifiedLoginData {
  token: string;
  userId: number;
  username: string;
  displayName?: string;
  role: string;
  departmentId?: string | null;
  regionId?: number | null;
  repId?: number | null;
}

export const salesAgentApi = {
  chat: (sessionId: string, msg: string) =>
    salesRequest.post<{ sessionId: string; reply: string; durationMs: number }>(
      '/agent/chat',
      { sessionId, message: msg },
    ),
  clearSession: (sessionId: string) =>
    salesRequest.delete(`/agent/session/${sessionId}`),
  chatStream: (conversationId: string | undefined, msg: string) =>
    fetch('/api/v1/chat/stream', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Authorization: `Bearer ${localStorage.getItem('token') || ''}`,
      },
      body: JSON.stringify({ mode: 'DATA', conversationId, question: msg }),
    }),
  quickQuestions: () =>
    salesRequest.get<{ sidebar: QuickQuestion[]; welcome: QuickQuestion[] }>(
      '/agent/quick-questions',
    ),
};

export interface QuickQuestion {
  icon: string;
  text: string;
}

export default salesRequest;
