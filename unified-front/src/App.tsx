import { useEffect, useState, useRef } from 'react';
import { Routes, Route, Navigate } from 'react-router-dom';
import { Spin } from 'antd';
import { useAuthStore } from '@/store/useAuthStore';
import { useSalesChatStore } from '@/store/useSalesChatStore';
import { authApi } from '@/api';
import { salesAuthApi } from '@/api/salesApi';
import MainLayout from '@/layout/MainLayout';
import LoginPage from '@/pages/Login';
import UnifiedChatPage from '@/pages/UnifiedChatPage';
import KnowledgeBasePage from '@/pages/KnowledgeBase';
import KbDocumentsPage from '@/pages/KbDocuments';
import EvalPage from '@/pages/Evaluation';
import DashboardPage from '@/pages/Dashboard';

function FullPageLoading() {
  return (
    <div className="min-h-screen flex items-center justify-center">
      <Spin size="large" tip="正在验证登录态..." />
    </div>
  );
}

function PrivateRoute({ children }: { children: React.ReactNode }) {
  const ragAuth = useAuthStore((s) => s.isAuthenticated());
  const salesAuth = useSalesChatStore((s) => !!s.saToken);
  return ragAuth || salesAuth ? <>{children}</> : <Navigate to="/login" replace />;
}

type VerifyStatus = 'pending' | 'ok' | 'fail';

function RagRoute({ children }: { children: React.ReactNode }) {
  const ragAuth = useAuthStore((s) => s.isAuthenticated());
  const [status, setStatus] = useState<VerifyStatus>('pending');
  const verifiedRef = useRef(false);

  useEffect(() => {
    if (!ragAuth) {
      setStatus('fail');
      return;
    }
    if (verifiedRef.current) return; // 同一会话只验证一次
    verifiedRef.current = true;
    authApi
      .me()
      .then((res) => {
        const role = res.data?.data?.role;
        // 统一 token 后，销售角色不能进入知识库页面
        if (role && role.startsWith('SALES_')) {
          window.location.replace('/sales');
          return;
        }
        setStatus('ok');
      })
      .catch(() => {
        // 401 已由拦截器处理；这里再清一遍本地状态
        useAuthStore.getState().logout();
        useSalesChatStore.getState().clearSalesAuth();
        setStatus('fail');
      });
  }, [ragAuth]);

  if (status === 'pending') return <FullPageLoading />;
  if (status === 'fail') return <Navigate to="/login?tab=rag&reason=rag-required" replace />;
  return <>{children}</>;
}

function SalesRoute({ children }: { children: React.ReactNode }) {
  const salesAuth = useSalesChatStore((s) => !!s.saToken);
  const [status, setStatus] = useState<VerifyStatus>('pending');
  const verifiedRef = useRef(false);

  useEffect(() => {
    if (!salesAuth) {
      setStatus('fail');
      return;
    }
    if (verifiedRef.current) return;
    verifiedRef.current = true;
    salesAuthApi
      .me()
      .then((res) => {
        const role = res.data?.data?.role;
        if (!role || !role.startsWith('SALES_')) {
          window.location.replace('/chat');
          return;
        }
        setStatus('ok');
      })
      .catch(() => {
        useSalesChatStore.getState().logout();
        setStatus('fail');
      });
  }, [salesAuth]);

  if (status === 'pending') return <FullPageLoading />;
  if (status === 'fail') return <Navigate to="/login?tab=sales&reason=sales-required" replace />;
  return <>{children}</>;
}

function SmartIndex() {
  const ragAuth = useAuthStore((s) => s.isAuthenticated());
  const salesAuth = useSalesChatStore((s) => !!s.saToken);
  if (ragAuth) return <Navigate to="/chat" replace />;
  if (salesAuth) return <Navigate to="/sales" replace />;
  return <Navigate to="/login" replace />;
}

export default function App() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route
        path="/"
        element={
          <PrivateRoute>
            <MainLayout />
          </PrivateRoute>
        }
      >
        <Route index element={<SmartIndex />} />
        <Route
          path="chat"
          element={
            <PrivateRoute>
              <UnifiedChatPage />
            </PrivateRoute>
          }
        />
        <Route
          path="kb"
          element={
            <RagRoute>
              <KnowledgeBasePage />
            </RagRoute>
          }
        />
        <Route
          path="kb/:kbId/documents"
          element={
            <RagRoute>
              <KbDocumentsPage />
            </RagRoute>
          }
        />
        <Route
          path="eval"
          element={
            <RagRoute>
              <EvalPage />
            </RagRoute>
          }
        />
        <Route
          path="dashboard"
          element={
            <RagRoute>
              <DashboardPage />
            </RagRoute>
          }
        />
        <Route
          path="sales"
          element={
            <SalesRoute>
              <Navigate to="/chat?mode=DATA" replace />
            </SalesRoute>
          }
        />
      </Route>
    </Routes>
  );
}
