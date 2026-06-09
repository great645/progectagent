import { useState } from 'react';
import { Outlet, useNavigate, useLocation } from 'react-router-dom';
import { Layout, Menu, Avatar, Dropdown, Button, Tag, Modal } from 'antd';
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
  LineChartOutlined,
  LockOutlined,
} from '@ant-design/icons';
import { useAuthStore } from '@/store/useAuthStore';
import { useSalesChatStore } from '@/store/useSalesChatStore';
import { authApi } from '@/api';
import { salesAuthApi } from '@/api/salesApi';
import ErrorBoundary from '@/components/ErrorBoundary';

const { Sider, Content, Header } = Layout;

const RAG_ROUTES = ['/chat', '/kb', '/eval', '/dashboard'];
const SALES_ROUTES = ['/sales'];

function isRagRoute(path: string): boolean {
  return RAG_ROUTES.some((r) => path.startsWith(r));
}

function isSalesRoute(path: string): boolean {
  return SALES_ROUTES.some((r) => path.startsWith(r));
}

export default function MainLayout() {
  const [collapsed, setCollapsed] = useState(false);
  const navigate = useNavigate();
  const location = useLocation();
  const { user, logout } = useAuthStore();
  const ragAuthenticated = useAuthStore((s) => s.isAuthenticated());
  const { salesUser, clearSalesAuth, saToken } = useSalesChatStore();
  const clearChatData = useSalesChatStore((s) => s.clearChatData);
  const isSalesAuth = !!saToken;
  const isRagAuth = ragAuthenticated;

  const handleLogout = async () => {
    try { await authApi.logout(); } catch {}
    try { await salesAuthApi.logout(); } catch {}
    logout();
    clearSalesAuth();
    navigate('/login');
  };

  const selectedKey = '/' + location.pathname.split('/')[1];

  const handleMenuClick = ({ key }: { key: string }) => {
    const needRagAuth = isRagRoute(key);
    const needSalesAuth = isSalesRoute(key);

    if (needRagAuth && !isRagAuth) {
      Modal.confirm({
        title: '需要登录知识库系统',
        content: '访问该模块需要先登录知识库系统，是否前往登录？',
        okText: '去登录',
        cancelText: '取消',
        onOk: () => navigate('/login?tab=rag&reason=rag-required'),
      });
      return;
    }

    if (needSalesAuth && !isSalesAuth) {
      Modal.confirm({
        title: '需要登录销售系统',
        content: '访问该模块需要先登录销售分析系统，是否前往登录？',
        okText: '去登录',
        cancelText: '取消',
        onOk: () => navigate('/login?tab=sales&reason=sales-required'),
      });
      return;
    }

    navigate(key);
  };

  const menuItems = [
    { type: 'group' as const, label: '知识库', key: 'group-kb' },
    {
      key: '/chat',
      icon: <MessageOutlined />,
      label: (
        <span className="flex items-center gap-2">
          智能问答
          {!isRagAuth && <LockOutlined className="text-[10px] text-gray-400" />}
        </span>
      ),
      disabled: false,
    },
    {
      key: '/kb',
      icon: <DatabaseOutlined />,
      label: (
        <span className="flex items-center gap-2">
          知识库管理
          {!isRagAuth && <LockOutlined className="text-[10px] text-gray-400" />}
        </span>
      ),
    },
    {
      key: '/eval',
      icon: <BarChartOutlined />,
      label: (
        <span className="flex items-center gap-2">
          效果评估
          {!isRagAuth && <LockOutlined className="text-[10px] text-gray-400" />}
        </span>
      ),
    },
    {
      key: '/dashboard',
      icon: <DashboardOutlined />,
      label: (
        <span className="flex items-center gap-2">
          监控面板
          {!isRagAuth && <LockOutlined className="text-[10px] text-gray-400" />}
        </span>
      ),
    },
    { type: 'group' as const, label: '销售分析', key: 'group-sales' },
    {
      key: '/sales',
      icon: <LineChartOutlined />,
      label: (
        <span className="flex items-center gap-2">
          销售数据助手
          {!isSalesAuth && <LockOutlined className="text-[10px] text-gray-400" />}
        </span>
      ),
    },
  ];

  const displayName = user?.username || salesUser?.username || '用户';
  const ragRole = user?.role || user?.departmentId;
  const salesRole = salesUser?.role === 'DIRECTOR'
    ? '总监'
    : salesUser?.role === 'SALES_MANAGER'
      ? '大区经理'
      : salesUser?.role
        ? '销售代表'
        : '';

  const dropdownItems: MenuProps['items'] = [
    {
      key: 'info',
      label: (
        <div className="px-2 py-1">
          <div className="font-medium text-gray-800">{displayName}</div>
          <div className="flex flex-wrap gap-1 mt-1">
            {isRagAuth && <Tag color="purple" className="!text-xs !m-0">知识库</Tag>}
            {isSalesAuth && <Tag color="cyan" className="!text-xs !m-0">销售</Tag>}
          </div>
        </div>
      ),
      disabled: true,
    },
    { type: 'divider' },
  ];

  if (isRagAuth) {
    dropdownItems.push({
      key: 'rag-logout',
      icon: <LogoutOutlined />,
      label: <span>退出知识库 ({user?.username || ''})</span>,
      onClick: () => {
        authApi.logout().catch(() => {});
        logout();
        if (!isSalesAuth) navigate('/login');
      },
    });
  }

  if (isSalesAuth) {
    dropdownItems.push({
      key: 'sales-logout',
      icon: <LogoutOutlined />,
      label: <span>退出销售系统 ({salesUser?.username || ''})</span>,
      onClick: () => {
        salesAuthApi.logout().catch(() => {});
        clearSalesAuth(); // clearSalesAuth 已包含清除聊天数据
        if (!isRagAuth) navigate('/login');
      },
    });
  }

  dropdownItems.push({ type: 'divider' });
  dropdownItems.push({
    key: 'all-logout',
    icon: <LogoutOutlined />,
    label: <span>全部退出</span>,
    danger: true,
    onClick: handleLogout,
  });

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
          <ThunderboltOutlined
            className="text-2xl"
            style={{ color: '#4f46e5' }}
          />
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
          onClick={handleMenuClick}
          className="border-none mt-2"
          style={{ background: 'transparent' }}
        />

        <div className="absolute bottom-4 left-0 right-0 px-4">
          {!collapsed && (
            <div className="glass-card p-3 text-center">
              <div className="text-xs text-gray-500">RAG + Sales Agent</div>
              <div className="flex justify-center gap-1 mt-1">
                {isRagAuth && <Tag color="purple" className="!text-[10px] !m-0 !py-0">RAG ✓</Tag>}
                {isSalesAuth && <Tag color="cyan" className="!text-[10px] !m-0 !py-0">Sales ✓</Tag>}
                {!isRagAuth && !isSalesAuth && (
                  <Tag color="default" className="!text-[10px] !m-0 !py-0">未登录</Tag>
                )}
              </div>
            </div>
          )}
        </div>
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
            {isRagRoute(location.pathname) && (
              <Tag color="purple" className="!text-xs">知识库</Tag>
            )}
            {isSalesRoute(location.pathname) && (
              <Tag color="cyan" className="!text-xs">销售分析</Tag>
            )}
          </div>

          <Dropdown
            menu={{ items: dropdownItems }}
            placement="bottomRight"
          >
            <div className="flex items-center cursor-pointer gap-2 hover:opacity-80 transition-opacity">
              <Avatar
                size={36}
                icon={<UserOutlined />}
                style={{ backgroundColor: isSalesRoute(location.pathname) ? '#06b6d4' : '#4f46e5' }}
              />
              <div className="hidden sm:flex flex-col">
                <span className="text-sm text-gray-700 leading-tight">
                  {displayName}
                </span>
                <span className="text-[10px] text-gray-400 leading-tight">
                  {isSalesRoute(location.pathname) ? salesRole : ragRole || ''}
                </span>
              </div>
            </div>
          </Dropdown>
        </Header>

        <Content className="overflow-auto p-6" style={{ background: '#f8fafc' }}>
          <ErrorBoundary>
            <Outlet />
          </ErrorBoundary>
        </Content>
      </Layout>
    </Layout>
  );
}
