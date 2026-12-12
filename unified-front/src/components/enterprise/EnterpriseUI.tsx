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

/**
 * 统一业务页头：参考终端日报/预警报告的深蓝报告头。
 * 左侧标题、右侧操作，底部放口径/系统标识。
 */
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
    <section className="report-hero">
      <div className="report-hero-glow" />
      <div className="report-hero-top">
        <span className="report-hero-eyebrow">中华人康医药 · 经营管控平台</span>
        <span className="report-hero-code">PLATFORM / BUSINESS CONTROL</span>
      </div>
      <div className="report-hero-main">
        <div className="min-w-0">
          <h1 className="report-hero-title">{title}</h1>
          {subtitle && <p className="report-hero-subtitle">{subtitle}</p>}
        </div>
        {extra && <div className="report-hero-extra">{extra}</div>}
      </div>
      <div className="report-hero-meta">
        <span>企业：中华人康医药（化名）</span>
        <span>口径：业务 / 财务 / 供应链</span>
        <span>模块：经营管控 P0</span>
      </div>
    </section>
  );
}

/**
 * 指标卡：参考报告中的统计条，白底 + 顶部色带，避免大面积渐变。
 */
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
