import companyLogo from '../assets/zhonghua-renkang.svg?raw';
import reportStyle from './report.css?inline';
import { useEffect, useState } from 'react';
import { Alert, Button, Spin } from 'antd';
import request from '@/api/request';

/**
 * 受控报告 iframe：报告 HTML 由后端 /api/v1/reports 验证登录+角色后返回，
 * 前端用 blob URL 渲染；查询参数通过 hash 传给报告内的脚本（避免 token 出现在 URL）。
 */
export default function ReportFrame({ fileName, query = '', title }: { fileName: string; query?: string; title: string }) {
  const [attempt, retry] = useState(0);
  const [url, setUrl] = useState<string>('');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string>('');

  useEffect(() => {
    let objectUrl = '';
    let cancelled = false;
    setLoading(true);
    setError('');
    request.get(`/reports/${fileName}`, { responseType: 'text', transformResponse: [(data) => data] })
      .then((res) => {
        if (cancelled) return;
        let html = String(res.data || '');
        // 报告原本用 location.search 读取 panel/only/expand；blob URL 的 query 改用 hash 传递
        html = html.split('location.search').join('(location.search || location.hash.slice(1))');
        if (!/<body\b/i.test(html)) throw new Error('报告内容无效');
        html = html.replace(/<\/head>/i, () => '<style>' + reportStyle + '</style></head>');
        // 仅装饰预警与共用的排名模板。原始脚本、打印标题、邮件模板均保留。
        if (fileName === 'terminal-warning.html' || fileName === 'terminal-ranking.html') {
          html = html.replace(/<div\s+class=["']cover-inner["']\s*>/i, opening =>
            opening + '<div class="report-identity">' + companyLogo + '</div>');
        }
        const blob = new Blob([html], { type: 'text/html;charset=utf-8' });
        objectUrl = URL.createObjectURL(blob);
        setUrl(query ? `${objectUrl}#${query}` : objectUrl);
      })
      .catch((err) => {
        if (cancelled) return;
        setError(err?.response?.status===403 ? '当前报告包含全公司数据，暂不支持按个人或区域查看。' : err?.response?.data?.message || '报告加载失败或无权访问');
      })
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => {
      cancelled = true;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [fileName, query, attempt]);

  if (loading) {
    return <div className="flex items-center justify-center h-[60vh]"><Spin size="large" /><span className="ml-3" role="status">正在加载{title}…</span></div>;
  }
  if (error) {
    return <Alert type="error" showIcon message="报告无法访问" description={error} action={<Button onClick={() => retry(n => n + 1)}>重新加载</Button>} />;
  }
  return (
    <>
    {(fileName === 'terminal-ranking.html' || fileName === 'terminal-warning.html') &&
      <div role="note" className="mb-2 text-xs text-slate-600">历史快照 · 数据期间以报表标注为准。报表使用统一快照，未按个人客户归属筛选。请勿跨范围转发。</div>}
    <iframe
      title={title}
      src={url}
      className="report-frame"
    />
    </>
  );
}
