import axios, { AxiosError, InternalAxiosRequestConfig } from 'axios';
import { message } from 'antd';
import type { ApiResponse } from '@/types';

const instance = axios.create({
  baseURL: '/api/v1',
  timeout: 60000,
  headers: { 'Content-Type': 'application/json' },
});

instance.interceptors.request.use((config: InternalAxiosRequestConfig) => {
  const token = localStorage.getItem('token');
  if (token && config.url !== '/auth/login') {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

// 🔒 P0 修复：401 重定向去重，防止多个 401 同时触发导致死循环
let isRedirecting = false;

instance.interceptors.response.use(
  (response) => response,
  (error: AxiosError<ApiResponse>) => {
    const status = error.response?.status;
    const msg = error.response?.data?.message;

    if (error.config?.url === '/auth/login') return Promise.reject(error);
    if (status === 401) {
      if (!isRedirecting) {
        isRedirecting = true;
        localStorage.removeItem('token');
        localStorage.removeItem('user');
        window.location.href = '/login';
        // 3 秒后允许再次重定向（避免单次刷新时无法重定向）
        setTimeout(() => { isRedirecting = false; }, 3000);
      }
    } else if (msg) {
      message.error(msg);
    }

    return Promise.reject(error);
  },
);

export default instance;
export { isRedirecting as __isRedirecting };
