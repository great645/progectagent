import { useEffect, useState } from 'react';
import { Alert, Button, Drawer, Spin, Tag } from 'antd';
import { Link } from 'react-router-dom';
import { approvalApi } from '@/api/approvalApi';
import { oaApi } from '@/api/oaApi';
import { useAuthStore } from '@/store/useAuthStore';
import { menuFor } from '@/utils/navigation';
import { homeForRole } from '@/utils/roleHome';

const frequent: Record<string, string[]> = {
  MEMBER: ['/oa', '/kb', '/chat'], HR: ['/org', '/approval-center', '/audit'],
  DEPT_MANAGER: ['/approval-center', '/org', '/oa'],
  FINANCE: ['/finance/ap-reconciliation', '/finance/payroll-adjustments', '/finance/payroll-payments', '/finance/budget'],
  SUPPLY_CHAIN: ['/supply-chain/procurement', '/supply-chain/inventory', '/supply-chain/production', '/terminal-review'],
  SALES_REP: ['/sales/tob', '/terminal-ranking', '/sales-performance'],
  SALES_MANAGER: ['/sales/tob', '/sales-performance', '/finance/bonus', '/approval-center'],
  SALES_DIRECTOR: ['/sales-performance', '/sales/tob', '/finance/bonus', '/terminal-review'],
  MANAGEMENT: ['/approval-center', '/finance', '/sales-performance', '/acceptance'],
  ADMIN: ['/org', '/master-data', '/audit', '/acceptance'],
};
type Entry = { id: number; no: string; title: string; next: string };
const taskClass = 'block py-2 border-b border-slate-100 hover:bg-slate-50 break-words';
function WorkSection({ title, rows, to, failed, close }: {
  title: string; rows: Entry[]; to: string; failed: boolean; close: () => void;
}) {
  return <section className="mb-6">
    <div className="flex items-center gap-2 mb-1"><h3 className="text-base font-semibold">{title}</h3>
      {!failed && <Tag>{rows.length}</Tag>}
      <Link className="ml-auto" to={to} onClick={close}>查看列表 →</Link>
    </div>
    {failed ? <Alert type="warning" message="查询失败，数量暂不可用" /> :
      rows.length ? rows.slice(0, 4).map(r => <Link className={taskClass}
        key={r.no + r.id} to={to} state={{ locate: r.no }} onClick={close}>
        <strong>{r.title}</strong>
        <div className="text-sm text-slate-600">{r.no} · {r.next}</div>
      </Link>) : <p className="text-slate-500 py-1">暂无{title}</p>}
  </section>;
}

export default function WorkTray() {
  const user = useAuthStore(s => s.user);
  const role = user?.role || '';
  const [open, setOpen] = useState(false);
  const [refresh, setRefresh] = useState(0);
  const [loading, setLoading] = useState(true);
  const [items, setItems] = useState<{ mine: Entry[]; returned: Entry[]; pending: Entry[]; myError: boolean; inboxError: boolean }>();
  const available = menuFor(role, '', user?.permissions?.pages);
  const hasInbox = available.some(i => i.path === '/approval-center');
  const close = () => setOpen(false);
  useEffect(() => {
    if (!open) return;
    let active = true;
    setLoading(true);
    Promise.allSettled([oaApi.requests('my'), hasInbox ? approvalApi.center() : Promise.resolve(null)])
      .then(([submitted, inbox]) => {
        if (!active) return;
        const mine = submitted.status === 'fulfilled' ? submitted.value.data.data : [];
        const decisions = inbox.status === 'fulfilled' ? inbox.value?.data.data || [] : [];
        const own = (status: string) => mine.filter(r => r.status === status).map(r => ({
          id: r.id, no: r.request_no, title: r.title,
          next: status === 'REJECTED' ? '查看审批意见，补充后重新发起' : '等待' + (r.current_approver || '审批人处理'),
        }));
        setItems({
          mine: own('PENDING'), returned: own('REJECTED'),
          pending: decisions.filter(r => r.canApprove === true && String(r.status).startsWith('PENDING')).map(r => ({
            id: r.sourceId, no: r.approvalNo, title: r.title, next: r.currentStepLabel || '核对单据并处理',
          })),
          myError: submitted.status === 'rejected', inboxError: inbox.status === 'rejected',
        });
        setLoading(false);
      });
    return () => { active = false; };
  }, [open, hasInbox, refresh, user?.userId]);
  return <>
    <Button size="small" onClick={() => setOpen(true)} className="ml-auto">我的工作</Button>
    <Drawer open={open} width={440} onClose={close} title="我的工作"
      extra={<Button size="small" onClick={() => setRefresh(n => n + 1)} loading={loading}>刷新</Button>}>
      {loading || !items ? <Spin /> : <>
        {hasInbox && <WorkSection title="待我审批" rows={items.pending} failed={items.inboxError}
          to="/approval-center?view=mine" close={close} />}
        <WorkSection title="我发起的在审申请" rows={items.mine} failed={items.myError} to="/oa?view=pending" close={close} />
        <WorkSection title="被驳回的申请" rows={items.returned} failed={items.myError} to="/oa?view=rejected" close={close} />
      </>}
      <h3 className="text-base font-semibold">岗位常用操作</h3>
      {(frequent[role] || [homeForRole(role)]).map(path => {
        const item = available.find(i => i.path === path);
        return item && <Link key={path} className={taskClass} to={path} onClick={close}>
          <strong>{item.title} →</strong><div className="text-sm text-slate-600">{item.task}</div>
        </Link>;
      })}
    </Drawer>
  </>;
}
