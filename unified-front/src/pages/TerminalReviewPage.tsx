import { useAuthStore } from '@/store/useAuthStore';
import { useDecision } from '@/components/enterprise/Decision';
import { useCallback, useEffect, useMemo, useState } from 'react';
import {
  Alert, App, Badge, Button, Card, Col, Descriptions, Divider, Empty, Input, Modal,
  Row, Segmented, Select, Space, Table, Tag,
} from 'antd';
import {
  AuditOutlined, CheckCircleOutlined, CloseCircleOutlined, FileSearchOutlined,
  InfoCircleOutlined, QuestionCircleOutlined, SafetyCertificateOutlined, WarningOutlined,
} from '@ant-design/icons';
import { enterpriseApi } from '@/api/enterpriseApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

const seats: Record<string, string> = {
  SALES: '销售', COMPLIANCE: '合规', FINANCE: '财务', SUPPLY_CHAIN: '供应链', MANAGEMENT: '管理层', ADMIN: '管理员',
};

const VERDICT_META: Record<string, { color: string; label: string }> = {
  EXCEEDED: { color: 'red', label: '层级超限' },
  DATA_GAP: { color: 'orange', label: '证据不足' },
  COMPLIANT: { color: 'green', label: '合规' },
  NOT_APPLICABLE: { color: 'default', label: '不适用' },
};

const REVIEW_META: Record<string, { color: string; label: string }> = {
  UNREVIEWED: { color: 'default', label: '待复核' },
  CONFIRMED_RISK: { color: 'red', label: '确认风险' },
  FALSE_POSITIVE: { color: 'green', label: '误报' },
  EXTERNAL_EVENT: { color: 'orange', label: '外部事件' },
  NEED_EVIDENCE: { color: 'orange', label: '待补证' },
};

const QUEUE_MODES = [
  { label: '风险队列', value: 'TODO' },
  { label: '全部可适用', value: 'ACTION' },
  { label: '已复核', value: 'REVIEWED' },
  { label: '不适用', value: 'EXEMPT' },
];

function riskColor(level?: string) {
  if (level === '高') return 'red';
  if (level === '中') return 'orange';
  if (level === '低') return 'green';
  return 'default';
}

export default function TerminalReviewPage() {
  const { message } = App.useApp();
  const confirm = useDecision();
  const [rows, setRows] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);
  const [keyword, setKeyword] = useState('');
  const [queueMode, setQueueMode] = useState('TODO');
  const [verdict, setVerdict] = useState('全部');
  const [selectedId, setSelectedId] = useState<number | null>(null);
  const role = useAuthStore(s => s.user?.role || '');
  const canReview = ['ADMIN', 'MANAGEMENT', 'SUPPLY_CHAIN', 'FINANCE', 'SALES_DIRECTOR'].includes(role);
  const [assigneeRole, setRole] = useState<string>();
  const [assigneeName, setName] = useState('');
  const [history,setHistory] = useState<any[]>([]);
  const [historyFailed,setHistoryFailed] = useState(false);
  const [tickets, setTickets] = useState<any[]>([]);
  const [ticketState, setTicketState] = useState('');
  const [revision, refresh] = useState(0);
  const [note, setNote] = useState('');
  const [saving, setSaving] = useState(false);
  const [helpOpen, setHelpOpen] = useState(false);

  const load = useCallback(() => {
    setLoading(true);
    enterpriseApi.twoInvoiceList()
      .then((res) => setRows(res.data.data || []))
      .catch(() => message.error('两票制核验加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);

  const summary = useMemo(() => ({
    total: rows.length,
    high: rows.filter((r) => r.verdict === 'EXCEEDED').length,
    gap: rows.filter((r) => r.verdict === 'DATA_GAP').length,
    compliant: rows.filter((r) => r.verdict === 'COMPLIANT').length,
    exempt: rows.filter((r) => r.verdict === 'NOT_APPLICABLE').length,
    riskPending: rows.filter((r) => r.actionable && r.verdict !== 'COMPLIANT' && r.review_status === 'UNREVIEWED').length,
    reviewed: rows.filter((r) => r.review_status && r.review_status !== 'UNREVIEWED').length,
  }), [rows]);

  const queue = useMemo(() => {
    const k = keyword.trim().toLowerCase();
    return rows
      .filter((r) => {
        if (queueMode === 'TODO') return r.actionable && r.verdict !== 'COMPLIANT' && r.review_status === 'UNREVIEWED';
        if (queueMode === 'ACTION') return r.actionable;
        if (queueMode === 'REVIEWED') return r.review_status && r.review_status !== 'UNREVIEWED';
        return !r.actionable;
      })
      .filter((r) => verdict === '全部' || r.verdict === verdict)
      .filter((r) => !k || `${r.terminal} ${r.product} ${r.verdict_reason}  ${r.risk_level}`.toLowerCase().includes(k))
      .sort((a, b) => {
        const p = (a.risk_priority ?? 9) - (b.risk_priority ?? 9);
        if (p !== 0) return p;
        const r = (a.review_status === 'UNREVIEWED' ? 0 : 1) - (b.review_status === 'UNREVIEWED' ? 0 : 1);
        return r !== 0 ? r : a.id - b.id;
      });
  }, [rows, queueMode, verdict, keyword]);

  const selected = useMemo(
    () => queue.find((r) => r.id === selectedId) || queue[0] || null,
    [rows, selectedId, queue],
  );

  useEffect(() => {
    if (!selected && queue.length > 0) setSelectedId(queue[0].id);
    if (selected && selected.id !== selectedId) setSelectedId(selected.id);
  }, [queue, selected, selectedId]);

  const reviewed = selected && selected.review_status !== 'UNREVIEWED';
  useEffect(()=>{
    let active=true;
    setHistory([]);
    setHistoryFailed(false);
    if (selected && canReview) enterpriseApi.reviewHistory(selected.id)
      .then(res=>{if(active)setHistory(res.data.data);})
      .catch(()=>{if(active)setHistoryFailed(true);});
    return ()=>{active=false;};
  },[selected?.id,canReview,revision,reviewed]);
  const ready = !!assigneeRole && !!assigneeName.trim();
  const assignment = { assigneeName: assigneeName.trim(), assigneeRole: assigneeRole || '' };
  const canDecide = canReview && !reviewed && selected?.actionable && selected.verdict !== 'COMPLIANT';
  useEffect(() => {
    setNote(''); setName(''); setRole(undefined);
    setTickets([]); setTicketState('');
    if (!reviewed) return;
    let active = true;
    setTicketState('正在核对关联工单…');
    enterpriseApi.tickets(selected.id).then(res => {
      if (!active) return;
      setTickets(res.data.data);
      setTicketState(res.data.data.length ? '' : '没有关联工单');
    }).catch(() => { if (active) setTicketState('工单读取失败，请重新查询'); });
    return () => { active = false; };
  }, [selected?.id, reviewed, revision]);

  const handleTicket = (ticket: any, action: 'close' | 'transfer') => {
    const label = action === 'close' ? '关闭工单' : '转派工单';
    confirm(label, <>工单 #{ticket.id} · {selected.terminal}<br />
      {action === 'transfer' && <div>转给 {seats[assignment.assigneeRole]} · {assignment.assigneeName}</div>}
      {note}</>, async () => {
      setSaving(true);
      try {
        await enterpriseApi.handleTicket(ticket.id, action, action === 'close' ? { note } : { ...assignment, note });
        message.success(action === 'close' ? '工单已关闭，复核结论保留' : '已登记新的负责人');
        refresh(v => v + 1);
      } catch { message.error('未确认处置结果，请刷新工单核对'); }
      finally { setSaving(false); }
    });
  };

  const review = async (status: string) => {
    if (!selected || !canDecide || saving || !note.trim() || (status !== 'FALSE_POSITIVE' && !ready)) return;
    setSaving(true);
    try {
      const res = await enterpriseApi.reviewTwoInvoice(selected.id, { status, note, ...(status !== 'FALSE_POSITIVE' && assignment) });
      const updated = res.data.data;
      setRows((prev) => prev.map((x) => x.id === selected.id ? { ...x, ...updated } : x));
      setQueueMode('REVIEWED');
      setSelectedId(selected.id);
      message.success('复核结果已保存，可在已复核队列查看');
    } catch {
      message.error('复核保存失败');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div>
      <PageHeader
        title="两票制复核"
        subtitle="从队列选择终端，核对票据链后填写意见并确认处理结果。"
        extra={
          <Space>
            <Tag color="blue">政策驱动</Tag>
            <Button icon={<QuestionCircleOutlined />} onClick={() => setHelpOpen(true)}>两票制说明</Button>
          </Space>
        }
      />

      <Row gutter={[14, 14]}>
        <Col xs={12} lg={4}><MetricCard label="全部核验记录" value={summary.total} /></Col>
        <Col xs={12} lg={4}><MetricCard label="风险待核" value={summary.riskPending} tone="amber" hint="仅层级超限/证据不足" /></Col>
        <Col xs={12} lg={4}><MetricCard label="层级超限" value={summary.high} tone="red" hint="需优先复核" /></Col>
        <Col xs={12} lg={4}><MetricCard label="证据不足" value={summary.gap} tone="amber" hint="转人工补证" /></Col>
        <Col xs={12} lg={4}><MetricCard label="合规" value={summary.compliant} tone="green" /></Col>
        <Col xs={12} lg={4}><MetricCard label="不适用" value={summary.exempt} tone="violet" hint="不进入风险队列" /></Col>
      </Row>

      <Card className="!mt-4" styles={{ body: { padding: 12 } }}>
        <Row gutter={[14, 14]}>
          <Col xs={24} lg={8}>
            <div className="report-section-title">
              <AuditOutlined /> 复核工作队列
              <Badge count={queue.length} showZero color="#2563eb" className="ml-2" />
            </div>
            <Space direction="vertical" size={8} className="w-full mt-3">
              <Input
                allowClear
                placeholder="搜索终端 / 产品 / 原因"
                value={keyword}
                onChange={(e) => setKeyword(e.target.value)}
              />
              <Segmented block value={queueMode} onChange={(v) => setQueueMode(String(v))} options={QUEUE_MODES} />
              <Select
                className="w-full"
                value={verdict}
                onChange={setVerdict}
                options={['全部', 'EXCEEDED', 'DATA_GAP', 'COMPLIANT', 'NOT_APPLICABLE'].map((v) => ({
                  label: v === '全部' ? '全部结论' : VERDICT_META[v].label,
                  value: v,
                }))}
              />
            </Space>

            <Button type="link" size="small" onClick={() => { setKeyword(''); setQueueMode('TODO'); setVerdict('全部'); }}>重置到待复核</Button>
              <div className="review-queue">
              {loading ? (
                <div className="py-10 text-center text-slate-400">加载中...</div>
              ) : queue.length === 0 ? (
                <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="当前队列没有记录" className="py-8" />
              ) : queue.map((r) => (
                <button
                  key={r.id}
                  type="button"
                  onClick={() => { setSelectedId(r.id);  }}
                  className={`review-queue-item ${selected?.id === r.id ? 'is-active' : ''}`}
                >
                  <div className="flex items-center justify-between gap-2">
                    <div className="flex items-center gap-2 min-w-0">
                      <Tag color={riskColor(r.risk_level)} className="!m-0">风险 {r.risk_level}</Tag>
                      <span className="font-medium text-slate-800 truncate">{r.terminal}</span>
                    </div>
                    <Tag color={VERDICT_META[r.verdict]?.color} className="!m-0">
                      {VERDICT_META[r.verdict]?.label}
                    </Tag>
                  </div>
                  <div className="mt-1 flex items-center justify-between text-xs text-slate-500">
                    <span>{r.product} · {r.terminal_type}</span>
                    <span>{r.sales_layers}/{r.max_invoice_layers} 层</span>
                  </div>
                  <div className="mt-1 flex items-center justify-between text-xs">
                    <Tag color={REVIEW_META[r.review_status]?.color} className="!m-0 !text-[10px]">
                      {REVIEW_META[r.review_status]?.label || '待复核'}
                    </Tag>
                    <span className="text-slate-400">#{r.id}</span>
                  </div>
                </button>
              ))}
            </div>
          </Col>

          <Col xs={24} lg={16}>
            <div className="report-section-title">
              <FileSearchOutlined /> 核验详情
              {selected && <span className="ml-2 text-xs font-normal text-slate-400">#{selected.id}</span>}
            </div>
            {!selected ? (
              <Empty description="从左侧队列选择一条核验记录" className="py-16" />
            ) : (
              <div className="mt-3">
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div>
                    <div className="flex items-center gap-2">
                      <span className="text-lg font-semibold text-slate-800">{selected.terminal}</span>
                      <Tag color={riskColor(selected.risk_level)}>风险 {selected.risk_level}</Tag>
                      <Tag color={VERDICT_META[selected.verdict]?.color}>{VERDICT_META[selected.verdict]?.label}</Tag>
                      <Tag color={REVIEW_META[selected.review_status]?.color}>
                        {REVIEW_META[selected.review_status]?.label || '待复核'}
                      </Tag>
                    </div>
                    <div className="mt-1 text-sm text-slate-500">
                      产品 {selected.product} · 终端类型 {selected.terminal_type} · 批次 {selected.batch_ym}
                    </div>
                  </div>
                  <Button icon={<FileSearchOutlined />} onClick={load}>刷新</Button>
                </div>

                <Alert
                  className="!mt-3"
                  type={selected.verdict === 'EXCEEDED' ? 'error' : selected.verdict === 'DATA_GAP' ? 'warning' : 'info'}
                  showIcon
                  message={`核验结论：${VERDICT_META[selected.verdict]?.label}（${selected.sales_layers} 层 / 政策上限 ${selected.max_invoice_layers} 层）`}
                  description={selected.verdict_reason}
                />

                <Descriptions size="small" column={3} bordered className="!mt-3">
                  <Descriptions.Item label="终端类型">{selected.terminal_type}</Descriptions.Item>
                  <Descriptions.Item label="政策上限">{selected.max_invoice_layers} 层</Descriptions.Item>
                  <Descriptions.Item label="实际购销发票">{selected.sales_layers} 层</Descriptions.Item>
                  <Descriptions.Item label="物流/委托配送">{selected.logistics_layers} 条（不计层）</Descriptions.Item>
                  <Descriptions.Item label="内部调拨">{selected.internal_layers} 条（不计层）</Descriptions.Item>
                  <Descriptions.Item label="风险优先级">{selected.risk_priority}</Descriptions.Item>
                  <Descriptions.Item label="政策依据" span={3}>{selected.legal_basis}</Descriptions.Item>
                </Descriptions>

                <Divider orientation="left" className="!my-3">发票链证据</Divider>
                <Table
                  size="small"
                  rowKey={(r: any) => r.invoice_no}
                  dataSource={selected.invoice_chain || []}
                  pagination={false}
                  locale={{ emptyText: '暂无发票链证据，结论为 DATA_GAP 时需人工补证' }}
                  columns={[
                    { title: '发票号', dataIndex: 'invoice_no', width: 150 },
                    { title: '开票方', dataIndex: 'invoice_from', ellipsis: true },
                    { title: '受票方', dataIndex: 'invoice_to', ellipsis: true },
                    { title: '类型', dataIndex: 'invoice_type', width: 140, render: (v: string) => v === 'SALES_INVOICE' ? '销售发票' : v === 'LOGISTICS_ONLY' ? '物流/委托配送' : v === 'INTERNAL_TRANSFER' ? '内部调拨' : v },
                    { title: '日期', dataIndex: 'invoice_date', width: 110 },
                  ]}
                />

                <Divider orientation="left" className="!my-3">人工复核</Divider>
                {canReview && historyFailed && <Alert type="warning" message="处置历史未载入"
                  action={<Button onClick={()=>refresh(v=>v+1)}>重试</Button>}/>}
                {canReview && history.length>0 && <details key={selected.id} className="mb-3">
                  <summary className="cursor-pointer">复核与处置历史（{history.length}）</summary>
                  {history.map(h=><div key={h.id} className="py-2 border-b break-words">
                    <strong>{({REVIEW:'人工复核',REOPEN:'重新打开',TICKET_TRANSFER:'登记转派',TICKET_CLOSE:'登记关闭'} as Record<string,string>)[h.action] || h.action}</strong>
                    {h.ticket_id && ' · 工单 #'+h.ticket_id} · {h.actor || '操作人缺失'} · {String(h.created_at).slice(0,19).replace('T',' ')}
                    <div>{h.note || '无原始说明'}</div>
                  </div>)}
                  <p>仅展示原始操作记录，转派记录不能证明已接收。</p>
                </details>}
                {!canReview && <Alert type="info" showIcon message="仅可查看证据和处置进度，请联系销售总监、财务或供应链复核。" />}
                {reviewed && <>
                  <div>复核人 {selected.reviewed_by || '—'} · {selected.review_note || '未填写说明'}</div>
                  <Button size="small" type="link" onClick={() => refresh(v => v + 1)}>刷新工单</Button>
                  <span role="status">{ticketState}</span>
                  {tickets.map(t => <Card size="small" key={t.id} title={'工单 #' + t.id + (t.status === 'OPEN' ? ' · 待处置' : ' · 已关闭')}>
                    {seats[t.assignee_role] || t.assignee_role} · {t.assignee_name || '未指派'} · {t.note}
                    {t.close_reason && <div>关闭原因　{t.close_reason} · {t.closed_by}</div>}
                    {canReview && t.status === 'OPEN' && <Space wrap>
                      <Button disabled={saving || !ready || !note.trim()} onClick={() => handleTicket(t, 'transfer')}>转派工单</Button>
                      <Button danger disabled={saving || !note.trim()} onClick={() => handleTicket(t, 'close')}>关闭工单</Button>
                    </Space>}
                  </Card>)}
                </>}
                {!reviewed && canReview && !canDecide && <span>该记录无须人工复核</span>}
                {(canDecide || (canReview && reviewed && tickets.some(t => t.status === 'OPEN'))) && <>
                <p className="my-2">{reviewed ? '关闭请填写处置结果和依据，转派另选岗位并填写接收人。' : '请填写核查说明。除误报外均需指定工单岗位和接收人。'}此处仅登记责任人，不自动通知，也不代表已接单。</p>
                <Space wrap className="mb-2">
                  <Select placeholder="处置岗位" aria-label="处置岗位" style={{ width: 136 }} options={Object.entries(seats).map(([value,label]) => ({ value, label }))}
                    value={assigneeRole} onChange={value => { setRole(value); setName(''); }} />
                  <Input placeholder="接收人姓名" maxLength={50} value={assigneeName} onChange={e => setName(e.target.value)} />
                </Space>
                <Input.TextArea
                  maxLength={500} rows={2}
                  value={note}
                  onChange={(e) => setNote(e.target.value)}
                  placeholder="填写核查说明、证据说明或处置意见"
                />
                {canDecide && <div className="flex flex-wrap items-center justify-between gap-2 mt-3">
                  <div className="text-xs text-slate-400">
                    复核记录会写回预警记录，并作为后续审计依据。
                  </div>
                  <Space wrap>
                    <Button disabled={!note.trim()} onClick={() => confirm(REVIEW_META['FALSE_POSITIVE']?.label || '保存复核', <>{selected.terminal} · {selected.product}<br />{note}</>, () => review('FALSE_POSITIVE'))} loading={saving} icon={<CheckCircleOutlined />}>误报</Button>
                    <Button disabled={!note.trim() || !ready} onClick={() => confirm(REVIEW_META['EXTERNAL_EVENT']?.label || '保存复核', <>{selected.terminal} · {selected.product}<br />{note}<br />交给 {seats[assignment.assigneeRole]} · {assignment.assigneeName}</>, () => review('EXTERNAL_EVENT'))} loading={saving} icon={<InfoCircleOutlined />}>外部事件</Button>
                    <Button disabled={!note.trim() || !ready} onClick={() => confirm(REVIEW_META['NEED_EVIDENCE']?.label || '保存复核', <>{selected.terminal} · {selected.product}<br />{note}<br />交给 {seats[assignment.assigneeRole]} · {assignment.assigneeName}</>, () => review('NEED_EVIDENCE'))} loading={saving} icon={<WarningOutlined />}>待补证</Button>
                    <Button danger disabled={!note.trim() || !ready} onClick={() => confirm(REVIEW_META['CONFIRMED_RISK']?.label || '保存复核', <>{selected.terminal} · {selected.product}<br />{note}<br />交给 {seats[assignment.assigneeRole]} · {assignment.assigneeName}</>, () => review('CONFIRMED_RISK'))} loading={saving} icon={<CloseCircleOutlined />}>确认风险</Button>
                  </Space>
                </div>}
                </>}
              </div>
            )}
          </Col>
        </Row>
      </Card>

      <Modal
        title="两票制是什么？本系统怎么计算？"
        open={helpOpen}
        onCancel={() => setHelpOpen(false)}
        footer={<Button type="primary" onClick={() => setHelpOpen(false)}>知道了</Button>}
        width={860}
      >
        <div className="space-y-4 text-sm leading-7 text-slate-700">
          <section>
            <div className="font-semibold text-slate-900 flex items-center gap-2">
              <SafetyCertificateOutlined className="text-blue-600" /> 一、两票制的定义
            </div>
            <p className="mt-1">
              两票制主要针对药品从生产到公立医疗机构的过程：药品生产企业到流通企业开一次发票，
              流通企业到公立医疗机构再开一次发票，原则上只允许两道购销发票。其目的是压缩流通环节、
              减少过票洗钱和虚高药价，政策依据包括国办发〔2017〕13号、国医改办发〔2016〕4号等。
            </p>
          </section>
          <section>
            <div className="font-semibold text-slate-900 flex items-center gap-2">
              <AuditOutlined className="text-blue-600" /> 二、本系统的计算范围
            </div>
            <p className="mt-1">
              系统不是简单看“上游是不是二级商”，而是按以下链条计算：
            </p>
            <ol className="list-decimal pl-5 mt-1 space-y-1">
              <li><b>终端类型</b>：优先读取客户/终端档案；未建档时按名称兜底识别医院、药房、其他。</li>
              <li><b>政策上限</b>：读取 <code>tw.two_invoice_policy</code> 的终端类型、药品类别和生效日期；当前演示使用 DEFAULT 全国默认政策，省级差异属于 P1。</li>
              <li><b>实际发票链</b>：读取 <code>tw.invoice_chain</code>，只统计 <code>SALES_INVOICE</code> 销售发票；物流/3PL 委托配送和集团内部调拨不计销售发票层级。</li>
              <li><b>结论</b>：公立医院超过政策上限 → 层级超限；证据缺失 → 证据不足；不适用终端 → 不进入风险队列。</li>
            </ol>
          </section>
          <section>
            <div className="font-semibold text-slate-900 flex items-center gap-2">
              <InfoCircleOutlined className="text-blue-600" /> 三、为什么会出现“2/99 不适用”
            </div>
            <p className="mt-1">
              99 层是<strong>未配置专门政策时的兜底上限</strong>，不是“允许 99 票”，也不是风险。
              这类记录代表当前终端类型（如零售、其他）不套用公立医院两票制硬规则，
              系统只保留发票链用于授权核验，因此默认不进入复核队列。
            </p>
          </section>
          <section>
            <div className="font-semibold text-slate-900 flex items-center gap-2">
              <WarningOutlined className="text-amber-600" /> 四、风险等级口径
            </div>
            <p className="mt-1">
              复核队列中的“风险等级”由核验结论推导，而不是沿用预警记录的原始高/中/低：
            </p>
            <div className="grid grid-cols-4 gap-2 mt-2 text-xs">
              <div className="rounded border border-red-200 bg-red-50 px-2 py-1">层级超限 → 高</div>
              <div className="rounded border border-amber-200 bg-amber-50 px-2 py-1">证据不足 → 中</div>
              <div className="rounded border border-emerald-200 bg-emerald-50 px-2 py-1">合规 → 低</div>
              <div className="rounded border border-slate-200 bg-slate-50 px-2 py-1">不适用 → 不进入队列</div>
            </div>
          </section>
          <section className="rounded border border-blue-200 bg-blue-50 p-3">
            <div className="font-semibold text-blue-900">当前边界</div>
            <p className="mt-1 text-blue-900/80">
              省级政策差异化、完整 3PL/集团调拨/进口总代理豁免证据、多模态发票 OCR 仍属于 P1；
              当前演示数据中有些发票链是种子数据，真实上线需接入发票/流向系统。
            </p>
          </section>
        </div>
      </Modal>
    </div>
  );
}
