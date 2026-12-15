import { useEffect, useState } from 'react';
import { Alert, Spin } from 'antd';
import request from '@/api/request';

/**
 * 受控报告 iframe：报告 HTML 由后端 /api/v1/reports 验证登录+角色后返回，
 * 前端用 blob URL 渲染；查询参数通过 hash 传给报告内的脚本（避免 token 出现在 URL）。
 */
export default function ReportFrame({ fileName, query = '', title }: { fileName: string; query?: string; title: string }) {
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
        const blob = new Blob([html], { type: 'text/html;charset=utf-8' });
        objectUrl = URL.createObjectURL(blob);
        setUrl(query ? `${objectUrl}#${query}` : objectUrl);
      })
      .catch((err) => {
        if (cancelled) return;
        setError(err?.response?.data?.message || '报告加载失败或无权访问');
      })
      .finally(() => { if (!cancelled) setLoading(false); });
    return () => {
      cancelled = true;
      if (objectUrl) URL.revokeObjectURL(objectUrl);
    };
  }, [fileName, query]);

  if (loading) {
    return <div className="flex items-center justify-center h-[60vh]"><Spin size="large" /></div>;
  }
  if (error) {
    return <Alert type="error" showIcon message="报告无法访问" description={error} />;
  }
  return (
    <iframe
      title={title}
      src={url}
      className="w-full border-0 rounded-2xl bg-white"
      style={{ height: 'calc(100vh - 112px)' }}
    />
  );
}
