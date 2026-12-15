import { useEffect, useState, useRef } from 'react';
import { Routes, Route, Navigate } from 'react-router-dom';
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
import { homeForRole, TERMINAL_ROLES } from '@/utils/roleHome';

export { homeForRole };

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

function RoleRoute({ roles, children }: { roles: string[]; children: React.ReactNode }) {
  const role = useAuthStore((s) => s.user?.role || '');
  const normalized = role.toUpperCase();
  const allowed = roles.some((r) => (r.endsWith('_*') ? normalized.startsWith(r.slice(0, -1)) : r === normalized));
  if (!allowed) {
    return <Result status="403" title="403" subTitle="当前角色无权访问该页面，请从左侧菜单进入对应模块" />;
  }
  return <>{children}</>;
}

const ANY_ROLE = ['ADMIN', 'MANAGEMENT', 'FINANCE', 'SUPPLY_CHAIN', 'HR', 'DEPT_MANAGER', 'MEMBER', 'SALES_REP', 'SALES_MANAGER', 'SALES_DIRECTOR'];
const TERMINAL_ALL = [...TERMINAL_ROLES, 'SALES_*'];
const FINANCE_ROLES = ['ADMIN', 'MANAGEMENT', 'FINANCE'];
const APPROVAL_ROLES = ['ADMIN', 'MANAGEMENT', 'FINANCE', 'HR', 'DEPT_MANAGER', 'SALES_MANAGER'];
const KNOWLEDGE_ROLES = ['ADMIN', 'MEMBER', 'HR', 'DEPT_MANAGER'];
const AUDIT_ROLES = ['ADMIN', 'MANAGEMENT', 'HR'];
const TOB_ROLES = ['ADMIN', 'MANAGEMENT', 'FINANCE', 'SALES_REP', 'SALES_MANAGER', 'SALES_DIRECTOR'];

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
            <RoleRoute roles={ANY_ROLE}>
              <UnifiedChatPage />
            </RoleRoute>
          }
        />
        <Route
          path="kb"
          element={
            <RoleRoute roles={KNOWLEDGE_ROLES}><RagRoute>
              <KnowledgeBasePage />
            </RagRoute></RoleRoute>
          }
        />
        <Route
          path="kb/:kbId/documents"
          element={
            <RoleRoute roles={KNOWLEDGE_ROLES}><RagRoute>
              <KbDocumentsPage />
            </RagRoute></RoleRoute>
          }
        />
        <Route
          path="eval"
          element={
            <RoleRoute roles={KNOWLEDGE_ROLES}><RagRoute>
              <EvalPage />
            </RagRoute></RoleRoute>
          }
        />
        <Route
          path="dashboard"
          element={
            <RoleRoute roles={KNOWLEDGE_ROLES}><RagRoute>
              <DashboardPage />
            </RagRoute></RoleRoute>
          }
        />
        <Route path="master-data" element={<PrivateRoute><RoleRoute roles={ANY_ROLE}><MasterDataPage /></RoleRoute></PrivateRoute>} />
        <Route path="org" element={<PrivateRoute><RoleRoute roles={ANY_ROLE}><OrgPage /></RoleRoute></PrivateRoute>} />
        <Route path="terminal-warning" element={<PrivateRoute><RoleRoute roles={TERMINAL_ALL}><TerminalWarningPage /></RoleRoute></PrivateRoute>} />
        <Route path="terminal-ranking" element={<PrivateRoute><RoleRoute roles={TERMINAL_ALL}><TerminalRankingPage /></RoleRoute></PrivateRoute>} />
        <Route path="terminal-sku" element={<PrivateRoute><RoleRoute roles={TERMINAL_ALL}><TerminalSkuPage /></RoleRoute></PrivateRoute>} />
        <Route path="terminal-diagnosis" element={<Navigate to="/terminal-warning" replace />} />
        <Route path="terminal-email" element={<PrivateRoute><RoleRoute roles={TERMINAL_ALL}><TerminalEmailPage /></RoleRoute></PrivateRoute>} />
        <Route path="terminal-review" element={<PrivateRoute><RoleRoute roles={TERMINAL_ALL}><TerminalReviewPage /></RoleRoute></PrivateRoute>} />
        <Route path="supply-chain" element={<PrivateRoute><RoleRoute roles={['ADMIN', 'MANAGEMENT', 'SUPPLY_CHAIN']}><SupplyOverviewPage /></RoleRoute></PrivateRoute>} />
        <Route path="supply-chain/inventory" element={<PrivateRoute><RoleRoute roles={['ADMIN', 'MANAGEMENT', 'SUPPLY_CHAIN']}><SupplyChainPage mode="inventory" /></RoleRoute></PrivateRoute>} />
        <Route path="supply-chain/procurement" element={<PrivateRoute><RoleRoute roles={['ADMIN', 'MANAGEMENT', 'SUPPLY_CHAIN']}><SupplyChainPage mode="procurement" /></RoleRoute></PrivateRoute>} />
        <Route path="supply-chain/production" element={<PrivateRoute><RoleRoute roles={['ADMIN', 'MANAGEMENT', 'SUPPLY_CHAIN']}><SupplyChainPage mode="production" /></RoleRoute></PrivateRoute>} />
        <Route path="supply-chain/planning" element={<PrivateRoute><RoleRoute roles={['ADMIN', 'MANAGEMENT', 'SUPPLY_CHAIN']}><SupplyChainPage mode="planning" /></RoleRoute></PrivateRoute>} />
        <Route path="finance" element={<PrivateRoute><RoleRoute roles={FINANCE_ROLES}><FinancePage /></RoleRoute></PrivateRoute>} />
        <Route path="finance/payroll-adjustments" element={<PrivateRoute><RoleRoute roles={FINANCE_ROLES}><FinancePayrollAdjustmentPage /></RoleRoute></PrivateRoute>} />
        <Route path="finance/payroll-payments" element={<PrivateRoute><RoleRoute roles={FINANCE_ROLES}><PayrollPaymentPage /></RoleRoute></PrivateRoute>} />
        <Route path="finance/bonus" element={<PrivateRoute><RoleRoute roles={[...FINANCE_ROLES, 'SALES_MANAGER']}><BonusPage /></RoleRoute></PrivateRoute>} />
        <Route path="finance/budget" element={<PrivateRoute><RoleRoute roles={FINANCE_ROLES}><BudgetPage /></RoleRoute></PrivateRoute>} />
        <Route path="finance/ap-reconciliation" element={<PrivateRoute><RoleRoute roles={FINANCE_ROLES}><FinanceReconciliationPage /></RoleRoute></PrivateRoute>} />
        <Route path="finance/ap" element={<Navigate to="/finance/ap-reconciliation" replace />} />
        <Route path="finance/reconciliation" element={<Navigate to="/finance/ap-reconciliation" replace />} />
        <Route path="finance/income-statement" element={<Navigate to="/finance" replace />} />
        <Route path="sales-performance" element={<PrivateRoute><RoleRoute roles={['ADMIN', 'MANAGEMENT', 'SALES_*']}><SalesPerformancePage /></RoleRoute></PrivateRoute>} />
        <Route path="sales/tob" element={<PrivateRoute><RoleRoute roles={TOB_ROLES}><SalesTobPage /></RoleRoute></PrivateRoute>} />
        <Route path="sales/customers" element={<Navigate to="/sales/tob" replace />} />
        <Route path="sales/orders" element={<Navigate to="/sales/tob" replace />} />
        <Route path="approval-center" element={<PrivateRoute><RoleRoute roles={APPROVAL_ROLES}><ApprovalCenterPage /></RoleRoute></PrivateRoute>} />
        <Route path="finance-approvals" element={<PrivateRoute><RoleRoute roles={FINANCE_ROLES}><ApprovalCenterPage mode="finance" /></RoleRoute></PrivateRoute>} />
        <Route path="oa" element={<PrivateRoute><RoleRoute roles={ANY_ROLE}><OaRequestPage /></RoleRoute></PrivateRoute>} />
        <Route path="approvals" element={<Navigate to="/approval-center" replace />} />
        <Route path="audit" element={<PrivateRoute><RoleRoute roles={AUDIT_ROLES}><AuditLogPage /></RoleRoute></PrivateRoute>} />
        <Route path="acceptance" element={<PrivateRoute><RoleRoute roles={['ADMIN', 'MANAGEMENT']}><AcceptancePage /></RoleRoute></PrivateRoute>} />
        <Route path="management" element={<Navigate to="/master-data" replace />} />
        <Route path="sales" element={<Navigate to="/sales-performance" replace />} />
      </Route>
    </Routes>
  );
}
