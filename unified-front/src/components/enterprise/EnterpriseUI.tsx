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
    <div className="flex items-start justify-between gap-4 mb-5">
      <div>
        <div className="text-2xl font-semibold text-slate-800">{title}</div>
        {subtitle && <div className="text-sm text-slate-400 mt-1">{subtitle}</div>}
      </div>
      {extra}
    </div>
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
  const colors: Record<string, string> = {
    blue: 'from-blue-50 to-indigo-50 border-indigo-100 text-indigo-700',
    green: 'from-emerald-50 to-teal-50 border-emerald-100 text-emerald-700',
    amber: 'from-amber-50 to-orange-50 border-amber-100 text-amber-700',
    red: 'from-rose-50 to-red-50 border-rose-100 text-rose-700',
    violet: 'from-violet-50 to-fuchsia-50 border-violet-100 text-violet-700',
  };
  return (
    <div className={`rounded-2xl border bg-gradient-to-br p-4 ${colors[tone]}`}>
      <div className="text-xs text-slate-500">{label}</div>
      <div className="text-2xl font-bold mt-2 text-slate-800">{value}</div>
      {hint && <div className="text-[11px] text-slate-400 mt-1">{hint}</div>}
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
      className={`!rounded-2xl !border-slate-200 ${className}`}
      title={<span className="text-sm font-semibold text-slate-700">{title}</span>}
      extra={extra}
      styles={{ body: { padding: 16 } }}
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
