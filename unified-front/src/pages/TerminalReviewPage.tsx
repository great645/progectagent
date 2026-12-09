import { useCallback, useEffect, useMemo, useState } from 'react';
import { App, Button, Card, Col, Descriptions, Input, Modal, Row, Select, Table, Tag } from 'antd';
import { CheckCircleOutlined, CloseCircleOutlined, FileSearchOutlined, WarningOutlined } from '@ant-design/icons';
import { enterpriseApi } from '@/api/enterpriseApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

const VERDICT_META: Record<string, { color: string; label: string }> = {
  COMPLIANT: { color: 'green', label: '合规' },
  EXCEEDED: { color: 'red', label: '层级超限' },
  DATA_GAP: { color: 'orange', label: '证据不足' },
  NOT_APPLICABLE: { color: 'blue', label: '不适用' },
};

const REVIEW_META: Record<string, { color: string; label: string }> = {
  UNREVIEWED: { color: 'default', label: '待复核' },
  CONFIRMED_RISK: { color: 'red', label: '确认风险' },
  FALSE_POSITIVE: { color: 'green', label: '误报' },
  EXTERNAL_EVENT: { color: 'orange', label: '外部事件' },
  NEED_EVIDENCE: { color: 'orange', label: '待补证' },
};

export default function TerminalReviewPage() {
  const { message } = App.useApp();
  const [rows, setRows] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);
  const [verdict, setVerdict] = useState('全部');
  const [keyword, setKeyword] = useState('');
  const [selected, setSelected] = useState<any>(null);
  const [note, setNote] = useState('');
  const [saving, setSaving] = useState(false);

  const load = useCallback(() => {
    setLoading(true);
    enterpriseApi.twoInvoiceList()
      .then((res) => setRows(res.data.data || []))
      .catch(() => message.error('两票制核验加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);

  const filtered = useMemo(() => rows.filter((r) => {
    const kv = verdict === '全部' || r.verdict === verdict;
    const k = keyword.trim().toLowerCase();
    return kv && (!k || `${r.terminal} ${r.product} ${r.verdict_reason}`.toLowerCase().includes(k));
  }), [rows, verdict, keyword]);

  const summary = useMemo(() => ({
    total: rows.length,
    exceeded: rows.filter((r) => r.verdict === 'EXCEEDED').length,
    gap: rows.filter((r) => r.verdict === 'DATA_GAP').length,
    reviewed: rows.filter((r) => r.review_status && r.review_status !== 'UNREVIEWED').length,
  }), [rows]);

  const review = async (status: string) => {
    if (!selected) return;
    setSaving(true);
    try {
      const res = await enterpriseApi.reviewTwoInvoice(selected.id, { status, note, assigneeRole: 'SALES' });
      const updated = res.data.data;
      setRows((prev) => prev.map((x) => x.id === selected.id ? { ...x, ...updated } : x));
      setSelected((prev: any) => ({ ...prev, ...updated }));
      setNote('');
      message.success('复核结果已保存');
    } catch {
      message.error('复核保存失败');
    } finally {
      setSaving(false);
    }
  };

  return (
    <div>
      <PageHeader
        title="两票制核验与复核"
        subtitle="按终端类型、省份政策与实际发票链判断；3PL/集团调拨/视同生产需证据，证据不足转人工"
        extra={<Tag color="blue">政策驱动</Tag>}
      />

      <Row gutter={[14, 14]}>
        <Col xs={12} lg={6}><MetricCard label="预警记录" value={summary.total} /></Col>
        <Col xs={12} lg={6}><MetricCard label="层级超限" value={summary.exceeded} tone="red" /></Col>
        <Col xs={12} lg={6}><MetricCard label="证据不足" value={summary.gap} tone="amber" /></Col>
        <Col xs={12} lg={6}><MetricCard label="已复核" value={summary.reviewed} tone="green" /></Col>
      </Row>

      <Card className="!mt-4 !rounded-2xl !border-slate-200" styles={{ body: { padding: 14 } }}>
        <div className="flex flex-wrap items-center gap-3 mb-3">
          <Input
            allowClear
            placeholder="搜索终端 / 产品 / 原因"
            value={keyword}
            onChange={(e) => setKeyword(e.target.value)}
            style={{ width: 280 }}
          />
          <Select
            value={verdict}
            onChange={setVerdict}
            style={{ width: 150 }}
            options={['全部', 'COMPLIANT', 'EXCEEDED', 'DATA_GAP', 'NOT_APPLICABLE'].map((v) => ({
              label: v === '全部' ? '全部结论' : VERDICT_META[v]?.label || v,
              value: v,
            }))}
          />
          <Button icon={<FileSearchOutlined />} onClick={load}>刷新</Button>
        </div>

        <Table
          size="small"
          rowKey="id"
          loading={loading}
          dataSource={filtered}
          pagination={{ pageSize: 10, showSizeChanger: false }}
          onRow={(row) => ({ onClick: () => { setSelected(row); setNote(row.review_note || ''); } })}
          rowClassName={(row) => row.id === selected?.id ? 'bg-blue-50 cursor-pointer' : 'cursor-pointer'}
          columns={[
            { title: '等级', dataIndex: 'level', width: 60, render: (v: string) => <Tag color={v === '高' ? 'red' : v === '中' ? 'orange' : 'default'}>{v}</Tag> },
            { title: '终端', dataIndex: 'terminal', ellipsis: true },
            { title: '产品', dataIndex: 'product', width: 90 },
            { title: '终端类型', dataIndex: 'terminal_type', width: 150, render: (v: string) => <Tag>{v || 'OTHER'}</Tag> },
            { title: '发票层级', width: 110, render: (_v, r: any) => `${r.sales_layers}/${r.max_invoice_layers}` },
            { title: '两票制结论', dataIndex: 'verdict', width: 110, render: (v: string) => <Tag color={VERDICT_META[v]?.color || 'default'}>{VERDICT_META[v]?.label || v}</Tag> },
            { title: '复核状态', dataIndex: 'review_status', width: 100, render: (v: string) => <Tag color={REVIEW_META[v]?.color || 'default'}>{REVIEW_META[v]?.label || v || '待复核'}</Tag> },
          ]}
        />
      </Card>

      <Modal
        open={!!selected}
        onCancel={() => setSelected(null)}
        footer={null}
        width={900}
        title={selected ? `${selected.terminal} · ${selected.product}` : ''}
      >
        {selected && (
          <div>
            <Descriptions size="small" column={2} bordered>
              <Descriptions.Item label="终端类型">{selected.terminal_type}</Descriptions.Item>
              <Descriptions.Item label="政策上限">{selected.max_invoice_layers} 票</Descriptions.Item>
              <Descriptions.Item label="实际购销发票">{selected.sales_layers} 层</Descriptions.Item>
              <Descriptions.Item label="物流/内部调拨">{selected.logistics_layers} / {selected.internal_layers}</Descriptions.Item>
              <Descriptions.Item label="结论" span={2}>
                <Tag color={VERDICT_META[selected.verdict]?.color || 'default'}>{VERDICT_META[selected.verdict]?.label || selected.verdict}</Tag>
                {selected.verdict_reason}
              </Descriptions.Item>
              <Descriptions.Item label="政策依据" span={2}>{selected.legal_basis}</Descriptions.Item>
            </Descriptions>

            <div className="mt-4 text-sm font-semibold text-slate-700">发票链证据</div>
            <Table
              size="small"
              rowKey={(r: any) => r.invoice_no}
              className="mt-2"
              dataSource={selected.invoice_chain || []}
              pagination={false}
              columns={[
                { title: '发票号', dataIndex: 'invoice_no', width: 140 },
                { title: '开票方', dataIndex: 'invoice_from', ellipsis: true },
                { title: '受票方', dataIndex: 'invoice_to', ellipsis: true },
                { title: '类型', dataIndex: 'invoice_type', width: 120 },
                { title: '日期', dataIndex: 'invoice_date', width: 110 },
              ]}
            />

            <div className="mt-4 text-sm font-semibold text-slate-700">人工复核</div>
            <Input.TextArea
              className="mt-2"
              rows={2}
              value={note}
              onChange={(e) => setNote(e.target.value)}
              placeholder="填写核查说明、证据或处置意见"
            />
            <div className="flex flex-wrap justify-end gap-2 mt-3">
              <Button onClick={() => review('FALSE_POSITIVE')} loading={saving} icon={<CheckCircleOutlined />}>误报</Button>
              <Button onClick={() => review('NEED_EVIDENCE')} loading={saving} icon={<WarningOutlined />}>待补证</Button>
              <Button danger onClick={() => review('CONFIRMED_RISK')} loading={saving} icon={<CloseCircleOutlined />}>确认风险</Button>
            </div>
          </div>
        )}
      </Modal>
    </div>
  );
}
