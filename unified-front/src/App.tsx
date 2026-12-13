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
import MasterDataPage from '@/pages/MasterData';
import OrgPage from '@/pages/OrgPage';
import TerminalWarningPage from '@/pages/TerminalWarningPage';
import TerminalRankingPage from '@/pages/TerminalRankingPage';
import TerminalSkuPage from '@/pages/TerminalSkuPage';
import TerminalEmailPage from '@/pages/TerminalEmailPage';
import TerminalReviewPage from '@/pages/TerminalReviewPage';
import SupplyChainPage from '@/pages/SupplyChainPage';
import FinancePage from '@/pages/FinancePage';
import FinancePayrollAdjustmentPage from '@/pages/FinancePayrollAdjustmentPage';
import PayrollPaymentPage from '@/pages/PayrollPaymentPage';
import BonusPage from '@/pages/BonusPage';
import BudgetPage from '@/pages/BudgetPage';
import SalesPerformancePage from '@/pages/SalesPerformancePage';
import AuditLogPage from '@/pages/AuditLogPage';
import ApprovalCenterPage from '@/pages/ApprovalCenterPage';
import OaRequestPage from '@/pages/OaRequestPage';

export function homeForRole(_role?: string | null): string {
  return '/terminal-warning';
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
        <Route path="master-data" element={<PrivateRoute><MasterDataPage /></PrivateRoute>} />
        <Route path="org" element={<PrivateRoute><OrgPage /></PrivateRoute>} />
        <Route path="terminal-warning" element={<PrivateRoute><TerminalWarningPage /></PrivateRoute>} />
        <Route path="terminal-ranking" element={<PrivateRoute><TerminalRankingPage /></PrivateRoute>} />
        <Route path="terminal-sku" element={<PrivateRoute><TerminalSkuPage /></PrivateRoute>} />
        <Route path="terminal-diagnosis" element={<Navigate to="/terminal-warning" replace />} />
        <Route path="terminal-email" element={<PrivateRoute><TerminalEmailPage /></PrivateRoute>} />
        <Route path="terminal-review" element={<PrivateRoute><TerminalReviewPage /></PrivateRoute>} />
        <Route path="supply-chain" element={<PrivateRoute><SupplyChainPage /></PrivateRoute>} />
        <Route path="finance" element={<PrivateRoute><FinancePage /></PrivateRoute>} />
        <Route path="finance/payroll-adjustments" element={<PrivateRoute><FinancePayrollAdjustmentPage /></PrivateRoute>} />
        <Route path="finance/payroll-payments" element={<PrivateRoute><PayrollPaymentPage /></PrivateRoute>} />
        <Route path="finance/bonus" element={<PrivateRoute><BonusPage /></PrivateRoute>} />
        <Route path="finance/budget" element={<PrivateRoute><BudgetPage /></PrivateRoute>} />
        <Route path="finance/income-statement" element={<Navigate to="/finance" replace />} />
        <Route path="sales-performance" element={<PrivateRoute><SalesPerformancePage /></PrivateRoute>} />
        <Route path="approval-center" element={<PrivateRoute><ApprovalCenterPage /></PrivateRoute>} />
        <Route path="finance-approvals" element={<PrivateRoute><ApprovalCenterPage mode="finance" /></PrivateRoute>} />
        <Route path="oa" element={<PrivateRoute><OaRequestPage /></PrivateRoute>} />
        <Route path="approvals" element={<Navigate to="/approval-center" replace />} />
        <Route path="audit" element={<PrivateRoute><AuditLogPage /></PrivateRoute>} />
        <Route path="acceptance" element={<Navigate to="/audit" replace />} />
        <Route path="management" element={<Navigate to="/master-data" replace />} />
        <Route path="sales" element={<Navigate to="/sales-performance" replace />} />
      </Route>
    </Routes>
  );
}
