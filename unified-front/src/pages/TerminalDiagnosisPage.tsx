import { useCallback, useEffect, useState } from 'react';
import { Alert, App, Button, Card, Col, Row, Spin, Table, Tag } from 'antd';
import { ThunderboltOutlined } from '@ant-design/icons';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import { enterpriseApi } from '@/api/enterpriseApi';
import { PageHeader } from '@/components/enterprise/EnterpriseUI';

function fmt(v: any) {
  if (v === null || v === undefined) return '—';
  return Number(v).toLocaleString('zh-CN');
}

export default function TerminalDiagnosisPage() {
  const { message } = App.useApp();
  const [rows, setRows] = useState<any[]>([]);
  const [selected, setSelected] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [generating, setGenerating] = useState(false);

  const load = useCallback(() => {
    setLoading(true);
    enterpriseApi.terminalRecords()
      .then((res) => {
        const list = res.data.data || [];
        setRows(list);
        setSelected((prev: any) => list.find((r: any) => r.id === prev?.id) || list[0] || null);
      })
      .catch(() => message.error('预警记录加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);

  const generate = async () => {
    if (!selected) return;
    setGenerating(true);
    try {
      const res = await enterpriseApi.diagnoseTerminal(selected.id);
      const data = res.data.data;
      setSelected((prev: any) => ({ ...prev, ai_description: data.description, ai_generated_at: new Date().toISOString() }));
      setRows((prev) => prev.map((r) => r.id === selected.id
        ? { ...r, ai_description: data.description, ai_generated_at: new Date().toISOString() }
        : r));
      message.success('预警说明已重新生成');
    } catch {
      message.error('生成失败，请检查模型服务');
    } finally {
      setGenerating(false);
    }
  };

  if (loading) return <div className="py-20 text-center"><Spin size="large" /></div>;

  return (
    <div>
      <PageHeader
        title="终端预警 AI 说明"
        subtitle="固定规则模板 + Agent 判断融合为一段预警说明，每天自动生成并写入预警记录"
        extra={<Tag color="blue">每日 08:10 自动生成</Tag>}
      />
      <Alert
        type="info"
        showIcon
        className="!mb-4"
        message="预警说明由规则事实和 AI 判断融合生成；数字以预警表为准，可手动重新生成。"
      />

      <Row gutter={[14, 14]}>
        <Col xs={24} lg={8}>
          <Card className="!rounded-2xl !border-slate-200" title="预警记录" styles={{ body: { padding: 12 } }}>
            <Table
              size="small"
              rowKey="id"
              dataSource={rows}
              pagination={{ pageSize: 8, showSizeChanger: false }}
              onRow={(row) => ({ onClick: () => setSelected(row) })}
              rowClassName={(row) => row.id === selected?.id ? 'bg-blue-50 cursor-pointer' : 'cursor-pointer'}
              columns={[
                { title: '等级', dataIndex: 'level', width: 60, render: (v: string) => <Tag color={v === '高' ? 'red' : v === '中' ? 'orange' : 'default'}>{v}</Tag> },
                { title: '终端', dataIndex: 'terminal', ellipsis: true },
                { title: '产品', dataIndex: 'product', width: 80 },
                {
                  title: '说明', dataIndex: 'ai_description', width: 60,
                  render: (v: string) => v ? <Tag color="blue">已生成</Tag> : <Tag>待生成</Tag>,
                },
              ]}
            />
          </Card>
        </Col>

        <Col xs={24} lg={16}>
          <Card
            className="!rounded-2xl !border-slate-200"
            title="预警说明"
            extra={selected?.ai_generated_at ? <span className="text-xs text-slate-400">生成于 {String(selected.ai_generated_at).slice(0, 19).replace('T', ' ')}</span> : null}
            styles={{ body: { padding: 18 } }}
          >
            {!selected ? (
              <div className="py-20 text-center text-slate-400">请选择左侧一条预警记录</div>
            ) : (
              <>
                <div className="flex flex-wrap items-center gap-2 mb-3">
                  <Tag color={selected.level === '高' ? 'red' : selected.level === '中' ? 'orange' : 'default'}>{selected.level}风险</Tag>
                  <span className="font-semibold text-slate-800">{selected.terminal}</span>
                  <span className="text-slate-400">· {selected.product}</span>
                  <div className="ml-auto flex gap-2">
                    <Button href="/terminal-warning" target="_blank">查看原始预警</Button>
                    <Button type="primary" icon={<ThunderboltOutlined />} loading={generating} onClick={generate}>
                      {selected.ai_description ? '重新生成说明' : '生成预警说明'}
                    </Button>
                  </div>
                </div>

                <div className="grid grid-cols-2 md:grid-cols-4 gap-2 text-xs text-slate-500 mb-4">
                  <div className="rounded-lg bg-slate-50 p-2">当月 <b className="text-slate-800">{fmt(selected.cur_qty)}</b></div>
                  <div className="rounded-lg bg-slate-50 p-2">2025月均 <b className="text-slate-800">{fmt(selected.y25_avg)}</b></div>
                  <div className="rounded-lg bg-slate-50 p-2">2026月均 <b className="text-slate-800">{fmt(selected.y26_avg)}</b></div>
                  <div className="rounded-lg bg-slate-50 p-2">触发 <b className="text-slate-800">{selected.trigger}</b></div>
                </div>

                <div className="rounded-xl border border-blue-100 bg-blue-50/40 p-4 leading-7 text-[14px] text-slate-700">
                  {generating ? (
                    <div className="py-10 text-center"><Spin tip="Agent 正在融合规则事实与处置决策..." /></div>
                  ) : selected.ai_description ? (
                    <ReactMarkdown remarkPlugins={[remarkGfm]}>{selected.ai_description}</ReactMarkdown>
                  ) : (
                    <div className="text-slate-500">
                      这条预警还没有生成说明。每日 08:10 的任务会自动生成；也可以点击“生成预警说明”立即生成。
                    </div>
                  )}
                </div>
              </>
            )}
          </Card>
        </Col>
      </Row>
    </div>
  );
}
