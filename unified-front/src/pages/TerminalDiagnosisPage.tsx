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
  const [result, setResult] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [diagnosing, setDiagnosing] = useState(false);

  const load = useCallback(() => {
    setLoading(true);
    enterpriseApi.terminalRecords()
      .then((res) => setRows(res.data.data || []))
      .catch(() => message.error('预警记录加载失败'))
      .finally(() => setLoading(false));
  }, [message]);

  useEffect(() => { load(); }, [load]);

  const diagnose = async () => {
    if (!selected) return;
    setDiagnosing(true);
    setResult(null);
    try {
      const res = await enterpriseApi.diagnoseTerminal(selected.id);
      setResult(res.data.data);
    } catch {
      message.error('AI 诊断失败，请检查模型服务');
    } finally {
      setDiagnosing(false);
    }
  };

  if (loading) return <div className="py-20 text-center"><Spin size="large" /></div>;

  return (
    <div>
      <PageHeader
        title="终端预警 AI 诊断"
        subtitle="规则引擎负责发现异常，Agent 负责解释证据、判断性质并给出跨部门处置建议"
        extra={<Tag color="blue">Agent 决策</Tag>}
      />
      <Alert
        type="info"
        showIcon
        className="!mb-4"
        message="诊断结果由模型基于预警表字段生成，只能引用已有数据；数字仍以预警表和原报告为准。"
      />

      <Row gutter={[14, 14]}>
        <Col xs={24} lg={9}>
          <Card className="!rounded-2xl !border-slate-200" title="预警记录" styles={{ body: { padding: 12 } }}>
            <Table
              size="small"
              rowKey="id"
              dataSource={rows}
              pagination={{ pageSize: 8, showSizeChanger: false }}
              onRow={(row) => ({ onClick: () => { setSelected(row); setResult(null); } })}
              rowClassName={(row) => row.id === selected?.id ? 'bg-blue-50 cursor-pointer' : 'cursor-pointer'}
              columns={[
                { title: '等级', dataIndex: 'level', width: 60, render: (v: string) => <Tag color={v === '高' ? 'red' : v === '中' ? 'orange' : 'default'}>{v}</Tag> },
                { title: '终端', dataIndex: 'terminal', ellipsis: true },
                { title: '产品', dataIndex: 'product', width: 80 },
              ]}
            />
          </Card>
        </Col>
        <Col xs={24} lg={15}>
          <Card className="!rounded-2xl !border-slate-200" title="诊断与决策" styles={{ body: { padding: 16 } }}>
            {!selected ? (
              <div className="py-20 text-center text-slate-400">请选择左侧一条预警记录</div>
            ) : (
              <>
                <div className="flex flex-wrap items-center gap-2 mb-3">
                  <Tag color={selected.level === '高' ? 'red' : selected.level === '中' ? 'orange' : 'default'}>{selected.level}风险</Tag>
                  <span className="font-semibold text-slate-800">{selected.terminal}</span>
                  <span className="text-slate-400">· {selected.product}</span>
                  <Button
                    type="primary"
                    icon={<ThunderboltOutlined />}
                    loading={diagnosing}
                    onClick={diagnose}
                    className="ml-auto"
                  >
                    AI 诊断
                  </Button>
                  <Button href="/terminal-warning" target="_blank">查看原始预警</Button>
                </div>

                <div className="grid grid-cols-2 md:grid-cols-4 gap-2 text-xs text-slate-500 mb-3">
                  <div className="rounded-lg bg-slate-50 p-2">当月 <b className="text-slate-800">{fmt(selected.cur_qty)}</b></div>
                  <div className="rounded-lg bg-slate-50 p-2">25月均 <b className="text-slate-800">{fmt(selected.y25_avg)}</b></div>
                  <div className="rounded-lg bg-slate-50 p-2">25最高 <b className="text-slate-800">{fmt(selected.y25_max)}</b></div>
                  <div className="rounded-lg bg-slate-50 p-2">触发 <b className="text-slate-800">{selected.trigger}</b></div>
                </div>

                {diagnosing && <div className="py-10 text-center"><Spin tip="Agent 正在分析证据与决策路径..." /></div>}

                {result && (
                  <div className="space-y-3">
                    <div className="rounded-xl border border-blue-100 bg-blue-50/60 p-3 text-xs text-slate-600 leading-6">
                      <div className="font-semibold text-slate-700 mb-1">规则模板（固定证据）</div>
                      {result.fixedTemplate}
                    </div>
                    <div className="rounded-xl border border-slate-200 bg-white p-4 prose prose-sm max-w-none">
                      <ReactMarkdown remarkPlugins={[remarkGfm]}>{result.analysis || ''}</ReactMarkdown>
                    </div>
                  </div>
                )}
              </>
            )}
          </Card>
        </Col>
      </Row>
    </div>
  );
}
