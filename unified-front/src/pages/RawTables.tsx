import { useEffect, useMemo, useState } from 'react';
import { Alert, Button, Empty, Select, Spin, Table, Tag } from 'antd';
import { enterpriseApi } from '@/api/enterpriseApi';
import { PageHeader } from '@/components/enterprise/EnterpriseUI';

interface RawTableMeta {
  key: string;
  schema: string;
  table: string;
  label: string;
  displayName: string;
  rowCount: number;
  columns: Array<{ name: string; display: string; type: string; typeName: string; nullable: boolean; position: number }>;
}

export function RawTables() {
  const [tables, setTables] = useState<RawTableMeta[]>([]);
  const [selected, setSelected] = useState('');
  const [detail, setDetail] = useState<any>(null);
  const [page, setPage] = useState(1);
  const [limit, setLimit] = useState(20);
  const [error, setError] = useState('');
  const [loading, setLoading] = useState(true);
  const [retry, setRetry] = useState(0);
  useEffect(() => {
    let active = true;
    setLoading(true);
    setError('');
    setDetail(null);
    async function load() {
      try {
        if (!selected) {
          const list = (await enterpriseApi.rawTables()).data.data || [];
          if (!active) return;
          setTables(list);
          setSelected(list[0]?.key || '');
        } else {
          const response = await enterpriseApi.rawTable(selected, { limit, offset: (page - 1) * limit });
          if (active) setDetail(response.data.data);
        }
      } catch {
        if (active) setError(selected ? '源表记录加载失败' : '源表目录加载失败');
      } finally {
        if (active) setLoading(false);
      }
    }
    load();
    return () => { active = false; };
  }, [selected, page, limit, retry]);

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

  const activeMeta = tables.find(table => table.key === selected);
  return <div>
    <PageHeader title="源表核查" subtitle="选择源表查看原始记录。字段下方显示数据类型和可空性。"
      extra={<Button loading={loading} onClick={() => setRetry(n => n + 1)}>刷新</Button>} />
    <section className="glass-card p-4">
      <div className="filter-row">
        <label htmlFor="source">源表</label>
        <Select showSearch id="source" style={{ width: 300, maxWidth: '100%' }} value={selected || undefined}
          placeholder="搜索表名" optionFilterProp="label"
          options={tables.map(t => ({ value: t.key, label: t.displayName || t.label || t.key }))}
          onChange={key => { setPage(1); setSelected(key); }} />
        <span role="status">{tables.length} 张表 · 当前 {detail?.rowCount ?? activeMeta?.rowCount ?? '—'} 条 · {detail?.columns?.length ?? '—'} 个字段</span>
      </div>
      {error ? <Alert type="error" message={error} showIcon action={<Button onClick={() => setRetry(n => n + 1)}>重试</Button>} />
        : loading ? <div className="text-center py-12"><Spin /> 正在加载记录…</div>
        : !selected ? <Empty description="暂无可查看的源表" />
        : <Table size="small" columns={columns} scroll={{ x: 'max-content' }}
          dataSource={(detail?.rows || []).map((row: object, index: number) => ({ ...row, __rowKey: index }))}
          rowKey="__rowKey" locale={{ emptyText: '该表暂无记录' }}
          pagination={{ current: page, pageSize: limit, total: Number(detail?.rowCount ?? activeMeta?.rowCount ?? 0),
            pageSizeOptions: [10, 20, 50, 100], showSizeChanger: true,
            showTotal: (total, [a,b]) => a + '–' + b + ' / ' + total + ' 条',
            onChange: (next, size) => { setLimit(size); setPage(size === limit ? next : 1); } }} />}
    </section>
  </div>;
}
