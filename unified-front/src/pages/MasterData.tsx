import { useCallback, useEffect, useMemo, useState } from 'react';
import { App, Col, Row, Spin, Table, Tabs, Tag } from 'antd';
import { enterpriseApi } from '@/api/enterpriseApi';
import { MetricCard, PageHeader } from '@/components/enterprise/EnterpriseUI';

interface RawTableMeta {
  key: string;
  schema: string;
  table: string;
  label: string;
  displayName: string;
  rowCount: number;
  columns: Array<{ name: string; display: string; type: string; typeName: string; nullable: boolean; position: number }>;
}

export default function MasterDataPage() {
  const { message } = App.useApp();
  const [tables, setTables] = useState<RawTableMeta[]>([]);
  const [selected, setSelected] = useState<string>('');
  const [detail, setDetail] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [detailLoading, setDetailLoading] = useState(false);

  const fetchTables = useCallback(async () => {
    try {
      const res = await enterpriseApi.rawTables();
      const list = res.data.data || [];
      setTables(list);
      if (!selected && list.length > 0) setSelected(list[0].key);
    } catch {
      message.error('原始表加载失败');
    } finally {
      setLoading(false);
    }
  }, [message, selected]);

  useEffect(() => {
    fetchTables();
  }, [fetchTables]);

  useEffect(() => {
    if (!selected) return;
    setDetailLoading(true);
    enterpriseApi.rawTable(selected, { limit: 100, offset: 0 })
      .then((res) => setDetail(res.data.data))
      .catch(() => message.error('原始表数据加载失败'))
      .finally(() => setDetailLoading(false));
  }, [selected, message]);

  const columns = useMemo(() => {
    if (!detail?.columns) return [];
    return detail.columns.map((col: any) => ({
      title: (
        <div className="flex flex-col">
          <span>{col.display}</span>
          <span className="text-[10px] font-normal text-slate-400">{col.typeName}{col.nullable ? ' · 可空' : ''}</span>
        </div>
      ),
      dataIndex: col.name,
      key: col.name,
      width: Math.max(120, Math.min(260, col.name.length * 14 + 40)),
      ellipsis: true,
      render: (value: any) => {
        if (value === null || value === undefined) return <Tag color="default">空</Tag>;
        if (typeof value === 'object') return <span>{JSON.stringify(value)}</span>;
        const labels: Record<string, string> = {
          ACTIVE: '有效', INACTIVE: '停用', ADMIN: '管理员', MEMBER: '知识库成员',
          SALES_REP: '销售代表', SALES_MANAGER: '大区经理', SALES_DIRECTOR: '销售总监',
          FINANCE: '财务', SUPPLY_CHAIN: '供应链', MANAGEMENT: '管理层',
        };
        return <span title={String(value)}>{labels[String(value)] || String(value)}</span>;
      },
    }));
  }, [detail]);

  if (loading) return <div className="py-20 text-center"><Spin size="large" /></div>;

  const totalRows = tables.reduce((sum, t) => sum + Number(t.rowCount || 0), 0);
  const activeMeta = tables.find((t) => t.key === selected);

  return (
    <div>
      <PageHeader
        title="主数据管理中心"
        subtitle="原始表直读：保留原始结构、字段中文名、字段类型、空值和行数，不做清洗、映射或质量评分"
        extra={<Tag color="default">原始表</Tag>}
      />

      <Row gutter={[14, 14]}>
        <Col xs={12} lg={6}><MetricCard label="原始表数量" value={tables.length} hint="当前接入的源表" /></Col>
        <Col xs={12} lg={6}><MetricCard label="总记录数" value={totalRows} hint="所有源表行数之和" tone="green" /></Col>
        <Col xs={12} lg={6}><MetricCard label="当前表记录数" value={activeMeta?.rowCount ?? 0} hint={activeMeta ? activeMeta.displayName : '未选择'} tone="amber" /></Col>
        <Col xs={12} lg={6}><MetricCard label="当前表字段数" value={detail?.columns?.length ?? 0} hint="字段中文名与类型" tone="violet" /></Col>
      </Row>

      <div className="mt-4 bg-white rounded-2xl border border-slate-200 p-4">
        <div className="text-xs text-slate-500 mb-3">
          下方内容直接来自数据库：字段名以中文展示，空值显示为“空”；表格最多预览 100 行。
        </div>
        <Tabs
          activeKey={selected}
          onChange={setSelected}
          items={tables.map((t) => ({
            key: t.key,
            label: (
              <span>
                {t.displayName || t.label}
                <span className="ml-1 text-[10px] text-slate-400">{t.rowCount}</span>
              </span>
            ),
            children: (
              <div>
                {detailLoading ? (
                  <div className="py-12 text-center"><Spin /></div>
                ) : detail ? (
                  <>
                    <div className="flex flex-wrap items-center gap-2 mb-3 text-xs text-slate-500">
                      <Tag color="blue">{detail.displayName}</Tag>
                      <span>行数 {detail.rowCount}</span>
                      <span>最多显示 {detail.limit}</span>
                      <span>起始行 {detail.offset}</span>
                    </div>
                    <Table
                      size="small"
                      rowKey={(row: any, index?: number) =>
                        String((detail.columns || []).map((c: any) => row[c.name]).join('|') || index)}
                      dataSource={detail.rows || []}
                      columns={columns}
                      scroll={{ x: 'max-content' }}
                      pagination={false}
                    />
                  </>
                ) : null}
              </div>
            ),
          }))}
        />
      </div>
    </div>
  );
}
