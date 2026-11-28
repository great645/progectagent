import { useEffect, useState, useRef } from 'react';
import { Routes, Route, Navigate } from 'react-router-dom';
import { Spin } from 'antd';
import { useAuthStore } from '@/store/useAuthStore';
import { authApi } from '@/api';
import MainLayout from '@/layout/MainLayout';
import LoginPage from '@/pages/Login';
import UnifiedChatPage from '@/pages/UnifiedChatPage';
import KnowledgeBasePage from '@/pages/KnowledgeBase';
import KbDocumentsPage from '@/pages/KbDocuments';
import EvalPage from '@/pages/Evaluation';
import DashboardPage from '@/pages/Dashboard';
import ManagementDashboardPage from '@/pages/ManagementDashboard';
import FinanceDashboardPage from '@/pages/FinanceDashboard';
import SalesDashboardPage from '@/pages/SalesDashboard';
import SupplyChainDashboardPage from '@/pages/SupplyChainDashboard';
import MasterDataPage from '@/pages/MasterData';

export function homeForRole(role?: string | null): string {
  if (role === 'FINANCE') return '/finance';
  if (role === 'SUPPLY_CHAIN') return '/supply-chain';
  if (role === 'MANAGEMENT' || role === 'ADMIN') return '/management';
  if (role?.startsWith('SALES_')) return '/sales';
  return '/chat';
}

function RoleRoute({ roles, children }: { roles: string[]; children: React.ReactNode }) {
  const role = useAuthStore((s) => s.user?.role);
  if (!role) return <Navigate to="/login" replace />;
  if (role === 'ADMIN' || roles.includes(role)) return <>{children}</>;
  return <Navigate to="/chat" replace />;
}

function FullPageLoading() {
  return (
    <div className="min-h-screen flex items-center justify-center">
      <Spin size="large" tip="正在验证登录态..." />
    </div>
  );
}

function PrivateRoute({ children }: { children: React.ReactNode }) {
  const authenticated = useAuthStore((s) => s.isAuthenticated());
  return authenticated ? <>{children}</> : <Navigate to="/login" replace />;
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
      .then(() => {
        setStatus('ok');
      })
      .catch(() => {
        // 401 已由拦截器处理；这里再清一遍本地状态
        useAuthStore.getState().logout();
        setStatus('fail');
      });
  }, [ragAuth]);

  if (status === 'pending') return <FullPageLoading />;
  if (status === 'fail') return <Navigate to="/login" replace />;
  return <>{children}</>;
}

function SmartIndex() {
  const authenticated = useAuthStore((s) => s.isAuthenticated());
  const role = useAuthStore((s) => s.user?.role);
  return <Navigate to={authenticated ? homeForRole(role) : '/login'} replace />;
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
            <RoleRoute roles={['SALES_REP', 'SALES_MANAGER', 'SALES_DIRECTOR', 'MANAGEMENT']}>
              <SalesDashboardPage />
            </RoleRoute>
          }
        />
        <Route
          path="management"
          element={
            <RoleRoute roles={['MANAGEMENT']}>
              <ManagementDashboardPage />
            </RoleRoute>
          }
        />
        <Route
          path="finance"
          element={
            <RoleRoute roles={['FINANCE', 'MANAGEMENT']}>
              <FinanceDashboardPage />
            </RoleRoute>
          }
        />
        <Route
          path="supply-chain"
          element={
            <RoleRoute roles={['SUPPLY_CHAIN', 'MANAGEMENT']}>
              <SupplyChainDashboardPage />
            </RoleRoute>
          }
        />
        <Route
          path="master-data"
          element={
            <PrivateRoute>
              <MasterDataPage />
            </PrivateRoute>
          }
        />
      </Route>
    </Routes>
  );
}
