import { useEffect, useState } from 'react';
import { Routes, Route, Navigate, useLocation, matchPath } from 'react-router-dom';
import { allows, rolesFor, destinations } from '@/utils/navigation';
import { Link } from 'react-router-dom';
import { Result, Spin } from 'antd';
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
import SupplyOverviewPage from '@/pages/SupplyOverviewPage';
import FinancePage from '@/pages/FinancePage';
import FinancePayrollAdjustmentPage from '@/pages/FinancePayrollAdjustmentPage';
import PayrollPaymentPage from '@/pages/PayrollPaymentPage';
import BonusPage from '@/pages/BonusPage';
import BudgetPage from '@/pages/BudgetPage';
import SalesPerformancePage from '@/pages/SalesPerformancePage';
import AuditLogPage from '@/pages/AuditLogPage';
import ApprovalCenterPage from '@/pages/ApprovalCenterPage';
import OaRequestPage from '@/pages/OaRequestPage';
import AcceptancePage from '@/pages/AcceptancePage';
import SalesTobPage from '@/pages/SalesTobPage';
import FinanceReconciliationPage from '@/pages/FinanceReconciliationPage';
import { homeForRole } from '@/utils/roleHome';

export { homeForRole };

function FullPageLoading() {
  return (
    <div className="min-h-screen flex items-center justify-center">
      <Spin size="large" /><span className="ml-3">正在验证登录状态…</span>
    </div>
  );
}

function PrivateRoute({ children }: { children: React.ReactNode }) {
  const authenticated = useAuthStore((s) => s.isAuthenticated());
  return authenticated ? <>{children}</> : <Navigate to="/login" replace />;
}

function RoleRoute({ roles, children }: { roles: string[]; children: React.ReactNode }) {
  const role = useAuthStore((s) => s.user?.role || '');
  const pages = useAuthStore(s => s.user?.permissions?.pages);
  const { pathname } = useLocation();
  const route = destinations.find(d => matchPath(d.path, pathname));
  if (!allows(roles, role) || (pages && (!route || !pages.includes(route.path)))) {
    return <Result status="403" title="无权访问此页面" subTitle="请从导航中选择当前角色可用的功能。" extra={<Link to="/">返回角色首页</Link>} />;
  }
  return <>{children}</>;
}

function SessionGate({ children }: { children: React.ReactNode }) {
  const [status, setStatus] = useState<'pending' | 'ok' | 'fail'>('pending');
  const [attempt, setAttempt] = useState(0);
  const token = useAuthStore(s => s.token);
  useEffect(() => {
    let active = true;
    if (!token) return;
    setStatus('pending');
    authApi.me().then(({ data }) => {
      if (!active || token !== useAuthStore.getState().token) return;
      if (data.code === 401) { useAuthStore.getState().logout(); return; }
      if (data.code !== 200 || !data.data?.role || !data.data.userId) throw Error('岗位信息不完整');
      useAuthStore.getState().setAuth({ ...data.data, userId: Number(data.data.userId), token }, token);
      setStatus('ok');
    }).catch(e => {
      if (!active) return;
      if (e?.response?.status === 401 || e?.response?.data?.code === 401) useAuthStore.getState().logout();
      else setStatus('fail');
    });
    return () => { active = false; };
  }, [token, attempt]);
  if (status === 'pending') return <FullPageLoading />;
  if (status === 'fail') return <Result status="warning" title="暂时无法核实登录岗位" subTitle="请检查连接后重试。"
    extra={<button onClick={() => setAttempt(n => n + 1)}>重新核实</button>} />;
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
            <SessionGate><MainLayout /></SessionGate>
          </PrivateRoute>
        }
      >
        <Route index element={<SmartIndex />} />
        <Route
          path="chat"
          element={
            <RoleRoute roles={rolesFor('/chat')}>
              <UnifiedChatPage />
            </RoleRoute>
          }
        />
        <Route
          path="kb"
          element={
            <RoleRoute roles={rolesFor('/kb')}>
              <KnowledgeBasePage />
            </RoleRoute>
          }
        />
        <Route
          path="kb/:kbId/documents"
          element={
            <RoleRoute roles={rolesFor('/kb/:kbId/documents')}>
              <KbDocumentsPage />
            </RoleRoute>
          }
        />
        <Route
          path="eval"
          element={
            <RoleRoute roles={rolesFor('/eval')}>
              <EvalPage />
            </RoleRoute>
          }
        />
        <Route
          path="dashboard"
          element={
            <RoleRoute roles={rolesFor('/dashboard')}>
              <DashboardPage />
            </RoleRoute>
          }
        />
        <Route path="master-data" element={<PrivateRoute><RoleRoute roles={rolesFor('/master-data')}><MasterDataPage /></RoleRoute></PrivateRoute>} />
        <Route path="org" element={<PrivateRoute><RoleRoute roles={rolesFor('/org')}><OrgPage /></RoleRoute></PrivateRoute>} />
        <Route path="terminal-warning" element={<PrivateRoute><RoleRoute roles={rolesFor('/terminal-warning')}><TerminalWarningPage /></RoleRoute></PrivateRoute>} />
        <Route path="terminal-ranking" element={<PrivateRoute><RoleRoute roles={rolesFor('/terminal-ranking')}><TerminalRankingPage /></RoleRoute></PrivateRoute>} />
        <Route path="terminal-sku" element={<PrivateRoute><RoleRoute roles={rolesFor('/terminal-sku')}><TerminalSkuPage /></RoleRoute></PrivateRoute>} />
        <Route path="terminal-diagnosis" element={<Navigate to="/terminal-warning" replace />} />
        <Route path="terminal-email" element={<PrivateRoute><RoleRoute roles={rolesFor('/terminal-email')}><TerminalEmailPage /></RoleRoute></PrivateRoute>} />
        <Route path="terminal-review" element={<PrivateRoute><RoleRoute roles={rolesFor('/terminal-review')}><TerminalReviewPage /></RoleRoute></PrivateRoute>} />
        <Route path="supply-chain" element={<PrivateRoute><RoleRoute roles={rolesFor('/supply-chain')}><SupplyOverviewPage /></RoleRoute></PrivateRoute>} />
        <Route path="supply-chain/inventory" element={<PrivateRoute><RoleRoute roles={rolesFor('/supply-chain/inventory')}><SupplyChainPage mode="inventory" /></RoleRoute></PrivateRoute>} />
        <Route path="supply-chain/procurement" element={<PrivateRoute><RoleRoute roles={rolesFor('/supply-chain/procurement')}><SupplyChainPage mode="procurement" /></RoleRoute></PrivateRoute>} />
        <Route path="supply-chain/production" element={<PrivateRoute><RoleRoute roles={rolesFor('/supply-chain/production')}><SupplyChainPage mode="production" /></RoleRoute></PrivateRoute>} />
        <Route path="supply-chain/planning" element={<PrivateRoute><RoleRoute roles={rolesFor('/supply-chain/planning')}><SupplyChainPage mode="planning" /></RoleRoute></PrivateRoute>} />
        <Route path="finance" element={<PrivateRoute><RoleRoute roles={rolesFor('/finance')}><FinancePage /></RoleRoute></PrivateRoute>} />
        <Route path="finance/payroll-adjustments" element={<PrivateRoute><RoleRoute roles={rolesFor('/finance/payroll-adjustments')}><FinancePayrollAdjustmentPage /></RoleRoute></PrivateRoute>} />
        <Route path="finance/payroll-payments" element={<PrivateRoute><RoleRoute roles={rolesFor('/finance/payroll-payments')}><PayrollPaymentPage /></RoleRoute></PrivateRoute>} />
        <Route path="finance/bonus" element={<PrivateRoute><RoleRoute roles={rolesFor('/finance/bonus')}><BonusPage /></RoleRoute></PrivateRoute>} />
        <Route path="finance/budget" element={<PrivateRoute><RoleRoute roles={rolesFor('/finance/budget')}><BudgetPage /></RoleRoute></PrivateRoute>} />
        <Route path="finance/ap-reconciliation" element={<PrivateRoute><RoleRoute roles={rolesFor('/finance/ap-reconciliation')}><FinanceReconciliationPage /></RoleRoute></PrivateRoute>} />
        <Route path="finance/ap" element={<Navigate to="/finance/ap-reconciliation" replace />} />
        <Route path="finance/reconciliation" element={<Navigate to="/finance/ap-reconciliation" replace />} />
        <Route path="finance/income-statement" element={<Navigate to="/finance" replace />} />
        <Route path="sales-performance" element={<PrivateRoute><RoleRoute roles={rolesFor('/sales-performance')}><SalesPerformancePage /></RoleRoute></PrivateRoute>} />
        <Route path="sales/tob" element={<PrivateRoute><RoleRoute roles={rolesFor('/sales/tob')}><SalesTobPage /></RoleRoute></PrivateRoute>} />
        <Route path="sales/customers" element={<Navigate to="/sales/tob" replace />} />
        <Route path="sales/orders" element={<Navigate to="/sales/tob?tab=orders" replace />} />
        <Route path="approval-center" element={<PrivateRoute><RoleRoute roles={rolesFor('/approval-center')}><ApprovalCenterPage /></RoleRoute></PrivateRoute>} />
        <Route path="finance-approvals" element={<PrivateRoute><RoleRoute roles={rolesFor('/finance-approvals')}><ApprovalCenterPage mode="finance" /></RoleRoute></PrivateRoute>} />
        <Route path="oa" element={<PrivateRoute><RoleRoute roles={rolesFor('/oa')}><OaRequestPage /></RoleRoute></PrivateRoute>} />
        <Route path="approvals" element={<Navigate to="/approval-center" replace />} />
        <Route path="audit" element={<PrivateRoute><RoleRoute roles={rolesFor('/audit')}><AuditLogPage /></RoleRoute></PrivateRoute>} />
        <Route path="acceptance" element={<PrivateRoute><RoleRoute roles={rolesFor('/acceptance')}><AcceptancePage /></RoleRoute></PrivateRoute>} />
        <Route path="management" element={<Navigate to="/master-data" replace />} />
        <Route path="sales" element={<Navigate to="/sales-performance" replace />} />
        <Route path="*" element={<Result status="404" title="页面不存在" subTitle="请检查地址或从导航重新进入。" extra={<Link to="/">返回角色首页</Link>} />} />
      </Route>
    </Routes>
  );
}
