import type { ReactNode } from 'react';
import { Card, Tag } from 'antd';

export function money(value: unknown): string {
  const n = Number(value ?? 0);
  if (Number.isNaN(n)) return '¥0';
  if (Math.abs(n) >= 100000000) return `¥${(n / 100000000).toFixed(2)}亿`;
  if (Math.abs(n) >= 10000) return `¥${(n / 10000).toFixed(1)}万`;
  return `¥${n.toLocaleString('zh-CN', { maximumFractionDigits: 0 })}`;
}

export function percent(value: unknown): string {
  const n = Number(value ?? 0);
  if (Number.isNaN(n)) return '0.00%';
  return `${n.toFixed(2)}%`;
}

export function PageHeader({
  title,
  subtitle,
  extra,
}: {
  title: string;
  subtitle?: string;
  extra?: ReactNode;
}) {
  return (
    <header className="task-header">
      <div>
        <h1>{title}</h1>
        {subtitle && <p>{subtitle}</p>}
      </div>
      {extra && <div className="task-actions">{extra}</div>}
    </header>
  );
}

export function MetricCard({
  label,
  value,
  hint,
  tone = 'blue',
}: {
  label: string;
  value: ReactNode;
  hint?: ReactNode;
  tone?: 'blue' | 'green' | 'amber' | 'red' | 'violet';
}) {
  return (
    <div className={`report-kpi report-kpi-${tone}`}>
      <div className="report-kpi-label">{label}</div>
      <div className="report-kpi-value">{value}</div>
      {hint && <div className="report-kpi-hint">{hint}</div>}
    </div>
  );
}

export function Panel({
  title,
  extra,
  children,
  className = '',
}: {
  title: string;
  extra?: ReactNode;
  children: ReactNode;
  className?: string;
}) {
  return (
    <Card
      className={`report-section ${className}`}
      title={<span>{title}</span>}
      extra={extra}
      styles={{ body: { padding: 14 } }}
    >
      {children}
    </Card>
  );
}

export function RiskTag({ level }: { level?: string }) {
  const map: Record<string, { color: string; text: string }> = {
    HIGH: { color: 'red', text: '高' },
    MEDIUM: { color: 'orange', text: '中' },
    LOW: { color: 'blue', text: '低' },
  };
  const v = map[level || 'LOW'] || map.LOW;
  return <Tag color={v.color}>{v.text}</Tag>;
}
