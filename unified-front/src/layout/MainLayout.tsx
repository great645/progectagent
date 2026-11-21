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
} from '@ant-design/icons';
import { useAuthStore } from '@/store/useAuthStore';
import { authApi } from '@/api';
import ErrorBoundary from '@/components/ErrorBoundary';

const { Sider, Content, Header } = Layout;

const RAG_ROUTES = ['/kb', '/eval', '/dashboard'];

function isRagRoute(path: string): boolean {
  return RAG_ROUTES.some((r) => path.startsWith(r));
}

export default function MainLayout() {
  const [collapsed, setCollapsed] = useState(false);
  const navigate = useNavigate();
  const location = useLocation();
  const { user, logout } = useAuthStore();

  const isSalesUser = !!user?.role?.startsWith('SALES_');
  const selectedKey = '/' + location.pathname.split('/')[1];

  const handleLogout = async () => {
    try {
      await authApi.logout();
    } catch {
      // 即使后端 session 已过期，也清理本地状态
    }
    logout();
    navigate('/login', { replace: true });
  };

  const menuItems = [
    { type: 'group' as const, label: '智能助手', key: 'group-chat' },
    {
      key: '/chat',
      icon: <MessageOutlined />,
      label: '智能对话',
    },
    ...(isSalesUser
      ? []
      : [
          {
            key: '/kb',
            icon: <DatabaseOutlined />,
            label: '知识库管理',
          },
          {
            key: '/eval',
            icon: <BarChartOutlined />,
            label: '效果评估',
          },
          {
            key: '/dashboard',
            icon: <DashboardOutlined />,
            label: '监控面板',
          },
        ]),
  ];

  const roleLabel = (() => {
    const role = user?.role || '';
    if (role === 'ADMIN') return '管理员';
    if (role === 'MEMBER') return `${user?.departmentId || ''} 成员`;
    if (role === 'SALES_DIRECTOR') return '销售总监';
    if (role === 'SALES_MANAGER') return '大区经理';
    if (role === 'SALES_REP') return '销售代表';
    return role;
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

        <div className="absolute bottom-4 left-0 right-0 px-4">
          {!collapsed && (
            <div className="glass-card p-3 text-center">
              <div className="text-xs text-gray-500">文档 + 数据 · 统一问答</div>
              <div className="flex justify-center mt-1">
                <Tag color={isSalesUser ? 'cyan' : 'purple'} className="!text-[10px] !m-0 !py-0">
                  {roleLabel || '未登录'}
                </Tag>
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
            <Tag color={isRagRoute(location.pathname) ? 'purple' : 'blue'} className="!text-xs">
              {isRagRoute(location.pathname) ? '知识库' : '统一问答'}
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

        <Content className="overflow-auto p-6" style={{ background: '#f8fafc' }}>
          <ErrorBoundary>
            <Outlet />
          </ErrorBoundary>
        </Content>
      </Layout>
    </Layout>
  );
}
