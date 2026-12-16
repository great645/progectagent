import { useState } from 'react';
import { Outlet, useNavigate, useLocation } from 'react-router-dom';
import { Layout, Menu, Avatar, Dropdown, Button, Tag } from 'antd';
import type { MenuProps } from 'antd';
import {
  MessageOutlined,
  DatabaseOutlined,
  BarChartOutlined,
  DashboardOutlined,
  LogoutOutlined,
  UserOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
  ThunderboltOutlined,
  ApartmentOutlined,
  AlertOutlined,
  FundOutlined,
  MailOutlined,
  TeamOutlined,
  ClusterOutlined,
  DollarOutlined,
  AuditOutlined,
  WalletOutlined,
  CalculatorOutlined,
  LineChartOutlined,
  AccountBookOutlined,
  ShopOutlined,
} from '@ant-design/icons';
import { useAuthStore } from '@/store/useAuthStore';
import { authApi } from '@/api';
import ErrorBoundary from '@/components/ErrorBoundary';

const { Sider, Content, Header } = Layout;

const ROUTE_TAGS: Record<string, string> = {
  '/terminal-warning': '异常预警',
  '/terminal-ranking': '终端排名',
  '/terminal-sku': 'SKU 排名',
  '/terminal-email': '邮件预览',
  '/terminal-review': '两票制复核',
  '/master-data': '主数据',
  '/org': '组织管理',
  '/supply-chain': '供应链',
  '/supply-chain/inventory': '库存与效期',
  '/supply-chain/procurement': '采购与验收',
  '/supply-chain/production': '生产与质量',
  '/supply-chain/planning': '计划与召回',
  '/finance': '财务总览',
  '/finance/payroll-adjustments': '工资调整',
  '/finance/payroll-payments': '工资支付',
  '/finance/bonus': '绩效奖金',
  '/finance/budget': '费用与预算',
  '/finance/income-statement': '收支总表',
  '/finance/ap-reconciliation': '应付与对账',
  '/finance/ap': '应付与对账',
  '/finance/reconciliation': '应付与对账',
  '/sales-performance': '销售绩效',
  '/sales/tob': '客户与订单',
  '/sales/customers': '客户与订单',
  '/sales/orders': '客户与订单',
  '/acceptance': '操作日志',
  '/approvals': '审批中心',
  '/audit': '全员操作日志',
  '/approval-center': '审批中心',
  '/finance-approvals': '财务审批',
  '/oa': 'OA 申请',
  '/chat': '智能体',
  '/kb': '知识库',
  '/eval': '效果评估',
  '/dashboard': '监控',
};

export default function MainLayout() {
  const [collapsed, setCollapsed] = useState(false);
  const navigate = useNavigate();
  const location = useLocation();
  const { user, logout } = useAuthStore();

  const isSalesUser = !!user?.role?.startsWith('SALES_');
  const role = user?.role || '';
  const isAdmin = role === 'ADMIN';
  const isExec = role === 'MANAGEMENT';
  const isFinance = role === 'FINANCE';
  const isSupply = role === 'SUPPLY_CHAIN';
  const isHr = role === 'HR';
  const isDeptManager = role === 'DEPT_MANAGER';
  const canTerminal = isAdmin || isExec || isSupply || isSalesUser;
  const canKnowledge = isAdmin || role === 'MEMBER' || isHr || isDeptManager;
  const canGovernance = isAdmin || isExec || isHr;
  const canSupply = isSupply || isAdmin || isExec;
  const canFinance = isFinance || isAdmin || isExec;
  const canBonus = canFinance || role === 'SALES_MANAGER';
  const canSalesPerf = isSalesUser || isAdmin || isExec;
  const canTob = isAdmin || isExec || isFinance || isSalesUser;
  const canApprovals = isAdmin || isExec || isFinance || isHr || isDeptManager || role === 'SALES_MANAGER';
  const canFinanceApproval = isAdmin || isExec || isFinance;
  const selectedKey = location.pathname;

  const handleLogout = async () => {
    try {
      await authApi.logout();
    } catch {
      // 即使后端 session 已过期，也清理本地状态
    }
    logout();
    navigate('/login', { replace: true });
  };

  const menuItems: MenuProps['items'] = [
    ...(canTerminal
      ? [
          { type: 'group' as const, label: '终端预警', key: 'group-terminal' },
          { key: '/terminal-warning', icon: <AlertOutlined />, label: '异常预警' },
          { key: '/terminal-ranking', icon: <FundOutlined />, label: '终端排名' },
          { key: '/terminal-sku', icon: <FundOutlined />, label: 'SKU Top200' },
          { key: '/terminal-email', icon: <MailOutlined />, label: '邮件预览' },
          { key: '/terminal-review', icon: <AlertOutlined />, label: '两票制复核' },
        ]
      : []),
    { type: 'group' as const, label: '数据资产', key: 'group-md' },
    { key: '/master-data', icon: <ApartmentOutlined />, label: '主数据管理中心' },
    { key: '/org', icon: <TeamOutlined />, label: '组织与员工' },
    ...(canTob
      ? [{ key: '/sales/tob', icon: <ShopOutlined />, label: '客户与订单' }]
      : []),
    ...(canGovernance
      ? [{ key: '/audit', icon: <DashboardOutlined />, label: '全员操作日志' }]
      : []),
    {
      type: 'group' as const,
      label: '审批',
      key: 'group-approval',
    },
    { key: '/oa', icon: <AuditOutlined />, label: 'OA 申请' },
    ...(canApprovals
      ? [
          { key: '/approval-center', icon: <AuditOutlined />, label: '审批中心' },
          ...(canFinanceApproval
            ? [{ key: '/finance-approvals', icon: <AuditOutlined />, label: '财务审批' }]
            : []),
        ]
      : []),
    ...(canSupply
      ? [
          { type: 'group' as const, label: '供应链', key: 'group-sc' },
          { key: '/supply-chain', icon: <ClusterOutlined />, label: '供应链总览' },
          { key: '/supply-chain/inventory', icon: <ApartmentOutlined />, label: '库存与效期' },
          { key: '/supply-chain/procurement', icon: <ApartmentOutlined />, label: '采购与验收' },
          { key: '/supply-chain/production', icon: <FundOutlined />, label: '生产与质量' },
          { key: '/supply-chain/planning', icon: <AuditOutlined />, label: '计划与召回' },
        ]
      : []),
    ...(canFinance || canSalesPerf || canBonus
      ? [
          { type: 'group' as const, label: '财务与绩效', key: 'group-fin' },
          ...(canFinance
            ? [
                { key: '/finance', icon: <DollarOutlined />, label: '财务总览' },
                { key: '/finance/ap-reconciliation', icon: <AccountBookOutlined />, label: '应付与对账' },
                { key: '/finance/payroll-adjustments', icon: <WalletOutlined />, label: '工资调整' },
                { key: '/finance/payroll-payments', icon: <AccountBookOutlined />, label: '工资支付' },
                { key: '/finance/bonus', icon: <CalculatorOutlined />, label: '绩效奖金' },
                { key: '/finance/budget', icon: <LineChartOutlined />, label: '费用与预算' },
              ]
            : canBonus
              ? [{ key: '/finance/bonus', icon: <CalculatorOutlined />, label: '绩效奖金' }]
              : []),
          ...(canSalesPerf ? [{ key: '/sales-performance', icon: <FundOutlined />, label: 'ToB 销售绩效' }] : []),
        ]
      : []),
    { type: 'group' as const, label: '智能助手', key: 'group-chat' },
    { key: '/chat', icon: <MessageOutlined />, label: '智能对话' },
    ...(canKnowledge
      ? [
          {
            type: 'group' as const,
            label: '知识库与运维',
            key: 'group-kb',
          },
          { key: '/kb', icon: <DatabaseOutlined />, label: '知识库管理' },
          { key: '/eval', icon: <BarChartOutlined />, label: '效果评估' },
          { key: '/dashboard', icon: <DashboardOutlined />, label: '监控面板' },
        ]
      : []),
  ];

  const roleLabel = (() => {
    const r = user?.role || '';
    if (r === 'ADMIN') return '平台管理员';
    if (r === 'MEMBER') return `${user?.departmentId || ''} 知识库成员`;
    if (r === 'FINANCE') return '财务中心';
    if (r === 'SUPPLY_CHAIN') return '供应链中心';
    if (r === 'MANAGEMENT') return '管理层';
    if (r === 'HR') return '人力资源';
    if (r === 'DEPT_MANAGER') return '部门主管';
    if (r === 'SALES_DIRECTOR') return '销售总监';
    if (r === 'SALES_MANAGER') return '大区经理';
    if (r === 'SALES_REP') return '销售代表';
    return r;
  })();

  const dropdownItems: MenuProps['items'] = [
    {
      key: 'info',
      label: (
        <div className="px-2 py-1">
          <div className="font-medium text-gray-800">{user?.username || '用户'}</div>
          <div className="mt-1">
            <Tag color={isSalesUser ? 'cyan' : 'purple'} className="!text-xs !m-0">
              {roleLabel || '未知角色'}
            </Tag>
          </div>
        </div>
      ),
      disabled: true,
    },
    { type: 'divider' },
    {
      key: 'logout',
      icon: <LogoutOutlined />,
      label: '退出登录',
      danger: true,
      onClick: handleLogout,
    },
  ];

  return (
    <Layout className="h-screen">
      <Sider
        trigger={null}
        collapsible
        collapsed={collapsed}
        width={240}
        style={{ background: '#ffffff', borderRight: '1px solid #e5e7eb' }}
      >
        <div className="h-16 flex items-center justify-center border-b border-gray-200 px-4">
          <ThunderboltOutlined className="text-2xl" style={{ color: '#4f46e5' }} />
          {!collapsed && (
            <span className="ml-3 text-lg font-bold gradient-text whitespace-nowrap">
              智能助手平台
            </span>
          )}
        </div>

        <Menu
          mode="inline"
          selectedKeys={[selectedKey]}
          items={menuItems}
          onClick={({ key }) => navigate(key)}
          className="border-none mt-2"
          style={{ background: 'transparent' }}
        />

      </Sider>

      <Layout>
        <Header
          className="flex items-center justify-between px-6 border-b border-gray-200"
          style={{ background: '#ffffff', height: 64, lineHeight: '64px' }}
        >
          <div className="flex items-center gap-3">
            <Button
              type="text"
              icon={collapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
              onClick={() => setCollapsed(!collapsed)}
              className="!text-gray-500 hover:!text-gray-800"
            />
            <Tag color="blue" className="!text-xs">
              {ROUTE_TAGS[selectedKey] || '智能助手平台'}
            </Tag>
          </div>

          <Dropdown menu={{ items: dropdownItems }} placement="bottomRight">
            <div className="flex items-center cursor-pointer gap-2 hover:opacity-80 transition-opacity">
              <Avatar size={36} icon={<UserOutlined />} style={{ backgroundColor: '#4f46e5' }} />
              <div className="hidden sm:flex flex-col">
                <span className="text-sm text-gray-700 leading-tight">
                  {user?.username || '用户'}
                </span>
                <span className="text-[10px] text-gray-400 leading-tight">{roleLabel}</span>
              </div>
            </div>
          </Dropdown>
        </Header>

        <Content className="report-page overflow-auto p-5" style={{ background: '#f3f6fb' }}>
          <ErrorBoundary>
            <Outlet />
          </ErrorBoundary>
        </Content>
      </Layout>
    </Layout>
  );
}
