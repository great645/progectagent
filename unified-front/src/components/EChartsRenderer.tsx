import { useRef, useEffect } from 'react';
import * as echarts from 'echarts';

interface EChartsRendererProps {
  option: Record<string, unknown>;
  height?: number;
}

const defaultOption = {
  backgroundColor: 'transparent',
  textStyle: { fontFamily: 'inherit', color: '#334155' },
  grid: { top: 40, right: 20, bottom: 40, left: 50, containLabel: true },
  tooltip: {
    trigger: 'axis',
    backgroundColor: 'rgba(15,23,42,0.9)',
    borderColor: 'rgba(255,255,255,0.1)',
    textStyle: { color: '#e2e8f0', fontSize: 13 },
    extraCssText: 'border-radius:10px;padding:10px 14px;box-shadow:0 8px 32px rgba(0,0,0,0.3)',
  },
  color: ['#4F46E5', '#06B6D4', '#10B981', '#F59E0B', '#EF4444', '#8B5CF6'],
};

function mergeOption(
  base: Record<string, unknown>,
  override: Record<string, unknown>,
): Record<string, unknown> {
  const result = { ...base, ...override };
  if (base.textStyle && override.textStyle) {
    result.textStyle = { ...base.textStyle, ...override.textStyle };
  }
  if (base.tooltip && override.tooltip) {
    result.tooltip = { ...base.tooltip, ...override.tooltip };
  }
  if (!override.grid) {
    result.grid = base.grid;
  }
  return result;
}

export default function EChartsRenderer({ option, height = 380 }: EChartsRendererProps) {
  const chartRef = useRef<HTMLDivElement>(null);
  const instanceRef = useRef<echarts.ECharts | null>(null);

  // 防御性校验：确保 option 是非空对象，防止 ECharts 内部 'in' 操作符报错
  const safeOption = option && typeof option === 'object' && !Array.isArray(option)
    ? option
    : null;

  useEffect(() => {
    if (!chartRef.current || !safeOption) return;
    instanceRef.current = echarts.init(chartRef.current);
    instanceRef.current.setOption(mergeOption(defaultOption, safeOption));

    const ro = new ResizeObserver(() => instanceRef.current?.resize());
    ro.observe(chartRef.current);

    return () => {
      ro.disconnect();
      instanceRef.current?.dispose();
      instanceRef.current = null;
    };
  }, []);

  useEffect(() => {
    if (instanceRef.current && safeOption) {
      instanceRef.current.setOption(mergeOption(defaultOption, safeOption), true);
    }
  }, [safeOption]);

  if (!safeOption) return null;

  return (
    <div
      className="w-full mt-3 rounded-xl overflow-hidden border border-gray-200 bg-white"
      style={{ boxShadow: '0 1px 3px rgba(0,0,0,0.04)' }}
    >
      <div ref={chartRef} style={{ width: '100%', height }} />
    </div>
  );
}
