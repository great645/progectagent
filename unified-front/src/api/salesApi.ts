import axios from 'axios';
import { message } from 'antd';
import type { SalesRegisterRequest } from '@/types/sales';

const salesRequest = axios.create({
  baseURL: '/',
  timeout: 60000,
  headers: { 'Content-Type': 'application/json' },
});

salesRequest.interceptors.request.use((config) => {
  const token = localStorage.getItem('sa-token');
  if (token) {
    config.headers['sa-token'] = token;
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
        localStorage.removeItem('sa-token');
        localStorage.removeItem('sales-user');
        if (chatKeyToRemove) localStorage.removeItem(chatKeyToRemove);
        window.location.href = '/login?tab=sales&reason=sales-required';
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
  login: (repId: number) =>
    salesRequest.post<{ token: string; username: string; role: string; repId: number }>(
      '/auth/login',
      { repId },
    ),
  loginByUsername: (data: { username: string; password: string }) =>
    salesRequest.post<{ token: string; username: string; role: string; repId: number }>(
      '/auth/login-by-username',
      data,
    ),
  register: (data: SalesRegisterRequest) =>
    salesRequest.post<{ token: string; username: string; role: string; repId: number; warning?: string }>(
      '/auth/register',
      data,
    ),
  me: () =>
    salesRequest.get<{ repId: number; username: string; role: string; regionId: number }>(
      '/auth/me',
    ),
  logout: () =>
    salesRequest.post('/auth/logout'),
};

export const salesAgentApi = {
  chat: (sessionId: string, msg: string) =>
    salesRequest.post<{ sessionId: string; reply: string; durationMs: number }>(
      '/agent/chat',
      { sessionId, message: msg },
    ),
  clearSession: (sessionId: string) =>
    salesRequest.delete(`/agent/session/${sessionId}`),
  chatStream: (sessionId: string, msg: string) =>
    fetch('/agent/chat/stream', {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'sa-token': localStorage.getItem('sa-token') || '',
      },
      body: JSON.stringify({ sessionId, message: msg }),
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
