import { useCallback, useEffect, useState } from 'react';
import { App, Button, Card, Col, Input, Row, Table, Tag } from 'antd';
import { CheckOutlined, CloseOutlined } from '@ant-design/icons';
import { approvalApi } from '@/api/approvalApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

function money(v: any) {
  if (v === null || v === undefined) return '—';
  return Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 2 });
}

export default function ApprovalPage() {
  const { message } = App.useApp();
  const [rows, setRows] = useState<any[]>([]);
  const [loading, setLoading] = useState(true);
  const [comment, setComment] = useState('');

  const load = useCallback(() => {
    setLoading(true);
    approvalApi.pending()
      .then((res) => setRows(res.data.data || []))
      .catch(() => message.error('待审批列表加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);

  const act = async (id: number, decision: 'APPROVED' | 'REJECTED') => {
    try {
      const res = await approvalApi.act(id, decision, comment);
      if (res.data.data?.status === 'PENDING') message.info('当前节点已通过，待下一级审批');
      else message.success(decision === 'APPROVED' ? '已审批通过' : '已驳回');
      setComment('');
      load();
    } catch {
      message.error('审批操作失败');
    }
  };

  return (
    <div>
      <PageHeader
        title="统一审批"
        subtitle="工资调整/奖金等经营事项统一审批；审批通过后自动生成支付计划"
        extra={<Tag color="blue">biz_approval</Tag>}
      />
      <Row gutter={[14, 14]}>
        <Col xs={12} lg={6}><MetricCard label="待审批" value={rows.length} tone="amber" /></Col>
        <Col xs={12} lg={6}><MetricCard label="工资调整" value={rows.filter((r) => r.biz_type === 'PAYROLL_ADJ').length} /></Col>
        <Col xs={12} lg={6}><MetricCard label="审批层级" value={rows[0]?.total_steps ?? 0} /></Col>
        <Col xs={12} lg={6}><MetricCard label="规则" value="财务→管理层" tone="green" /></Col>
      </Row>
      <Card className="!mt-4 !rounded-2xl !border-slate-200" styles={{ body: { padding: 14 } }}>
        <div className="flex items-center gap-2 mb-3">
          <Input
            value={comment}
            onChange={(e) => setComment(e.target.value)}
            placeholder="审批意见（可选）"
            style={{ width: 360 }}
          />
          <span className="text-xs text-slate-400">审批动作会写入审批步骤和评论，工资类审批联动财务支付计划。</span>
        </div>
        <Table
          size="small"
          rowKey="id"
          loading={loading}
          dataSource={rows}
          pagination={false}
          columns={[
            { title: '审批单', dataIndex: 'approval_no', width: 190 },
            { title: '类型', dataIndex: 'type', width: 120 },
            { title: '标题', dataIndex: 'title', ellipsis: true },
            { title: '申请人', dataIndex: 'applicant', width: 90 },
            { title: '金额', dataIndex: 'amount', width: 100, align: 'right', render: money },
            { title: '进度', width: 90, render: (_v, r: any) => `${r.current_step}/${r.total_steps}` },
            { title: '状态', dataIndex: 'status', width: 90, render: (v: string) => <Tag color={v === 'PENDING' ? 'orange' : 'green'}>{v}</Tag> },
            {
              title: '操作', width: 160, render: (_v, r: any) => (
                <div className="flex gap-1">
                  <Button size="small" type="primary" icon={<CheckOutlined />} onClick={() => act(r.id, 'APPROVED')}>通过</Button>
                  <Button size="small" danger icon={<CloseOutlined />} onClick={() => act(r.id, 'REJECTED')}>驳回</Button>
                </div>
              ),
            },
          ]}
        />
      </Card>
    </div>
  );
}
