import { useEffect, useState } from 'react';
import { Link, Outlet, useLocation, useNavigate, matchPath } from 'react-router-dom';
import { Button, Drawer, Dropdown, Grid, Input } from 'antd';
import { ApartmentOutlined, AuditOutlined, BellOutlined, BookOutlined, DownOutlined,
  FundOutlined, HomeOutlined, LogoutOutlined, MenuOutlined, SafetyOutlined,
  SearchOutlined, ShopOutlined, WalletOutlined } from '@ant-design/icons';
import { useAuthStore } from '@/store/useAuthStore';
import { authApi } from '@/api';
import ErrorBoundary from '@/components/ErrorBoundary';
import { menuFor, destinations } from '@/utils/navigation';
import WorkTray from './WorkTray';
import { homeForRole } from '@/utils/roleHome';

const biOverviews = new Set(['/finance', '/supply-chain', '/sales-performance', '/dashboard']);

const icons: Record<string, React.ReactNode> = {
  协同办公: <AuditOutlined />, 终端预警: <BellOutlined />, 销售与绩效: <FundOutlined />,
  财务中心: <WalletOutlined />, 供应链: <ShopOutlined />, 基础资料: <ApartmentOutlined />,
  智能助手: <BookOutlined />, 平台治理: <SafetyOutlined />,
};

export default function MainLayout() {
  const { user, logout } = useAuthStore();
  const navigate = useNavigate();
  const { pathname } = useLocation();
  const wide = Grid.useBreakpoint().lg;
  const [open, setOpen] = useState(false);
  const [collapsed, setCollapsed] = useState(false);
  const [closedGroups, setClosedGroups] = useState<ReadonlySet<string>>(() => new Set());
  const [query, setQuery] = useState('');
  const role = user?.role || '';
  const home = homeForRole(role);
  const current = destinations.find(item => matchPath(item.path, pathname));
  const active = current?.path.includes(':') ? '/kb' : current?.path;
  const menu = menuFor(role, query, user?.permissions?.pages);
  const groups = [...new Set(menu.map(item => item.group))];

  useEffect(() => {
    document.title = (current?.title || '工作台') + ' · 经营管控平台';
    setOpen(false);
    setQuery('');
  }, [pathname, current]);

  useEffect(() => {
    if (!wide || collapsed || !active) return;
    document.querySelector('.workspace > .sidebar a[aria-current="page"]')
      ?.scrollIntoView({ block: 'nearest' });
  }, [active, wide, collapsed]);

  const handleLogout = async () => {
    try {
      await authApi.logout();
    } catch {
      // 即使后端 session 已过期，也清理本地状态
    }
    logout();
    navigate('/login', { replace: true });
  };

  const roleLabel = (() => {
    const r = user?.role || '';
    if (r === 'ADMIN') return '平台管理员';
    if (r === 'MEMBER') return '成员';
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


  const nav = <nav aria-label="业务导航" className="sidebar">
    <Link className="brand" to={home}>
      <span className="brand-mark"><img src="/brand.svg" width="25" height="25" alt="" /></span>
      <span className="brand-word"><strong>中华人康</strong><small>经营管控平台</small></span>
    </Link>
    <Input allowClear prefix={<SearchOutlined />} placeholder="搜索页面或任务" value={query}
      onChange={e => setQuery(e.target.value)} onPressEnter={() => {
        if (menu.length === 1) { navigate(menu[0].path); setQuery(''); setOpen(false); }
      }} />
    <div className="sections">
      {groups.map(group => <details key={group} open={!!query.trim() || !closedGroups.has(group)}>
        <summary onClick={event => {
          event.preventDefault();
          if (query.trim()) return;
          setClosedGroups(previous => {
            const next = new Set(previous);
            if (next.has(group)) next.delete(group);
            else next.add(group);
            return next;
          });
        }}>{icons[group]}{group}<DownOutlined /></summary>
        {menu.filter(item => item.group === group).map(item =>
          <Link aria-current={active === item.path ? 'page' : undefined} to={item.path}
            key={item.path} title={item.task} onClick={() => { setOpen(false); setQuery(''); }}>{item.title}</Link>)}
      </details>)}
      {!menu.length && <p className="p-3 text-slate-500">没有匹配的页面，请更换关键词。</p>}
    </div>
    <Link to={home} className="home-link"><HomeOutlined /> 返回角色首页</Link>
  </nav>;

  return <div className="workspace">
    {wide && !collapsed && nav}
    <Drawer placement="left" width={266} open={!wide && open} onClose={() => setOpen(false)}
      title="业务导航" styles={{ body: { padding: 0 } }}>{nav}</Drawer>
    <div className="workspace-body">
      <header className="context">
        <Button type="text" aria-label="切换导航" aria-expanded={wide ? !collapsed : open} icon={<MenuOutlined />}
          onClick={() => wide ? setCollapsed(previous => !previous) : setOpen(previous => !previous)} />
        <span className="hidden sm:inline">{current?.group || '工作台'}　/</span>
        <strong>{current?.title || '访问提示'}</strong>
        <WorkTray />
        <Dropdown trigger={['click']} menu={{ items: [
          { key: 'account', disabled: true, label: user?.username + ' · ' + roleLabel },
          { key: 'logout', icon: <LogoutOutlined />, label: '退出登录', onClick: handleLogout },
        ] }}>
          <button className="account"><span className="hidden sm:inline">{user?.username}</span>{roleLabel}<DownOutlined /></button>
        </Dropdown>
      </header>
      <main className={biOverviews.has(pathname) ? 'report-page bi-overview' : 'report-page'} key={pathname}>
        <ErrorBoundary><Outlet /></ErrorBoundary>
      </main>
    </div>
  </div>;
}
