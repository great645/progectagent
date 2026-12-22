import { Input } from 'antd';
import { useState, useEffect, useCallback, useRef } from 'react';
import { useParams, useNavigate, useSearchParams } from 'react-router-dom';
import {
  Button, Upload, Table, Tag, Space, Progress, App, Popconfirm, Tooltip,
} from 'antd';
import {
  UploadOutlined, ArrowLeftOutlined, ReloadOutlined,
  DeleteOutlined, DownloadOutlined, FileTextOutlined, FilePdfOutlined,
  FileMarkdownOutlined, FileUnknownOutlined, CheckCircleOutlined,
  ClockCircleOutlined, SyncOutlined, CloseCircleOutlined,
} from '@ant-design/icons';
import type { UploadProps } from 'antd';
import dayjs from 'dayjs';
import { kbApi } from '@/api';
import type { KbDocument } from '@/types';
import { PageHeader } from '@/components/enterprise/EnterpriseUI';

const FILE_ICONS: Record<string, React.ReactNode> = {
  PDF: <FilePdfOutlined className="text-red-400" />,
  TXT: <FileTextOutlined className="text-blue-400" />,
  MARKDOWN: <FileMarkdownOutlined className="text-green-400" />,
  MD: <FileMarkdownOutlined className="text-green-400" />,
  DOCX: <FileTextOutlined className="text-primary-400" />,
};

const STATUS_MAP: Record<string, { color: string; icon: React.ReactNode; text: string }> = {
  PENDING: { color: 'default', icon: <ClockCircleOutlined />, text: '待处理' },
  PROCESSING: { color: 'processing', icon: <SyncOutlined spin />, text: '索引中' },
  DONE: { color: 'success', icon: <CheckCircleOutlined />, text: '已完成' },
  FAILED: { color: 'error', icon: <CloseCircleOutlined />, text: '失败' },
};

export default function KbDocumentsPage() {
  const { kbId } = useParams<{ kbId: string }>();
  const navigate = useNavigate();
  const [documents, setDocuments] = useState<KbDocument[]>([]);
  const [loading, setLoading] = useState(false);
  const [uploading, setUploading] = useState(false);
  const [query, setQuery] = useState('');
  const [params,setParams] = useSearchParams();
  const citation = params.get("document");
  const sourceVersion = params.get('version');
  const citedDocument = documents.find(d=>String(d.id)===citation);
  const [loadFailed,setLoadFailed] = useState(false);
  const matches = documents.filter(item => (!citation || String(item.id) === citation) && item.fileName?.toLowerCase().includes(query.trim().toLowerCase()));
  const { message } = App.useApp();
  const pollingRef = useRef<ReturnType<typeof setInterval>>();

  const numKbId = Number(kbId);
  const [library, setLibrary] = useState<{ id: number; name: string; permission?: string }>();
  const canWrite = library?.id === numKbId && ['ADMIN', 'WRITE'].includes(library.permission || '');
  useEffect(() => {
    let active = true;
    setLibrary(undefined);
    kbApi.list().then(res => {
      if (active) setLibrary(res.data.data.find(kb => kb.id === numKbId));
    }).catch(() => { if (active) message.warning('未能确认维护权限，暂时只读'); });
    return () => { active = false; };
  }, [message, numKbId]);

  const requestVersion = useRef(0);
  useEffect(() => { setDocuments([]); return () => {requestVersion.current++;}; },[numKbId]);
  const fetchDocuments = useCallback(async () => {
    if (!kbId) return;
    const version = ++requestVersion.current;
    setLoading(true);
    setLoadFailed(false);
    try {
      const res = await kbApi.getDocuments(numKbId);
      if (version !== requestVersion.current) return;
      if (res.data.code !== 200) throw new Error('读取失败');
      setDocuments(res.data.data);
    } catch (err: any) {
      if (version !== requestVersion.current) return;
      setDocuments([]);
      setLoadFailed(true);
      if (err.response?.status === 403) {
        message.error('没有该知识库的阅读权限，请联系知识库管理员');
        navigate('/kb');
        return;
      }
    }
    setLoading(false);
  }, [kbId, numKbId, message]);

  useEffect(() => {
    fetchDocuments();
  }, [fetchDocuments]);

  useEffect(() => {
    const hasPending = documents.some((d) =>
      d.status === 'PENDING' || d.status === 'PROCESSING',
    );
    if (hasPending) {
      pollingRef.current = setInterval(fetchDocuments, 5000);
    }
    return () => {
      if (pollingRef.current) clearInterval(pollingRef.current);
    };
  }, [documents, fetchDocuments]);

  const uploadProps: UploadProps = {
    name: 'file',
    multiple: true,
    showUploadList: false,
    accept: '.pdf,.txt,.md,.docx',
    customRequest: async ({ file, onSuccess, onError }) => {
      setUploading(true);
      try {
        const res = await kbApi.uploadDocument(numKbId, file as File);
        if (res.data.code === 200) {
          message.success(`${(file as File).name} 上传成功，开始索引...`);
          onSuccess?.(res.data);
          fetchDocuments();
        }
      } catch (err: any) {
        message.error(err.response?.data?.message || '上传失败');
        onError?.(err);
      }
      setUploading(false);
    },
  };

  const handleDelete = async (docId: number) => {
    try {
      await kbApi.deleteDocument(numKbId, docId);
      message.success('文档已删除');
      fetchDocuments();
    } catch (err: any) {
      message.error(err.response?.data?.message || '删除失败');
    }
  };

  const handleDownload = async (record: KbDocument) => {
    try {
      const res = await kbApi.downloadDocument(numKbId, record.id);
      const blob = new Blob([res.data]);
      const url = window.URL.createObjectURL(blob);
      const a = document.createElement('a');
      a.href = url;
      a.download = record.fileName;
      document.body.appendChild(a);
      a.click();
      window.URL.revokeObjectURL(url);
      document.body.removeChild(a);
    } catch (err: any) {
      message.error(err.response?.data?.message || '下载失败');
    }
  };

  const handleReindex = async (docId: number) => {
    try {
      await kbApi.reindexDocument(numKbId, docId);
      message.success('已提交重建索引任务');
      fetchDocuments();
    } catch (err: any) {
      message.error(err.response?.data?.message || '重建失败');
    }
  };

  const formatFileSize = (bytes: number) => {
    if (bytes < 1024) return bytes + ' B';
    if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + ' KB';
    return (bytes / (1024 * 1024)).toFixed(1) + ' MB';
  };

  const columns = [
    {
      title: '文件',
      dataIndex: 'fileName',
      key: 'fileName',
      render: (name: string, record: KbDocument) => (
        <div className="flex items-center gap-3">
          <div className="w-10 h-10 rounded-lg bg-gray-100 flex items-center justify-center border border-gray-200 text-lg">
            {FILE_ICONS[record.fileType] || <FileUnknownOutlined />}
          </div>
          <div>
            <div className="font-medium text-gray-800 text-sm">{name}</div>
            <div className="text-xs text-gray-500 mt-0.5">
              {formatFileSize(record.fileSize)} · v{record.version}
            </div>
          </div>
        </div>
      ),
    },
    {
      title: '状态',
      dataIndex: 'status',
      key: 'status',
      width: 130,
      render: (status: string, record: KbDocument) => {
        const st = STATUS_MAP[status] || STATUS_MAP.PENDING;
        return (
          <Tooltip title={record.errorMsg || undefined}>
            <Tag icon={st.icon} color={st.color}>{st.text}</Tag>
          </Tooltip>
        );
      },
    },
    {
      title: 'Chunks',
      dataIndex: 'chunkCount',
      key: 'chunkCount',
      width: 100,
      render: (count: number) => (
        <span className="text-gray-500">{count || '-'}</span>
      ),
    },
    {
      title: 'Tokens',
      dataIndex: 'tokenCount',
      key: 'tokenCount',
      width: 120,
      render: (count: number) => (
        <span className="text-gray-500">{count ? count.toLocaleString() : '-'}</span>
      ),
    },
    {
      title: '上传时间',
      dataIndex: 'uploadedAt',
      key: 'uploadedAt',
      width: 160,
      render: (t: string) => (
        <span className="text-gray-500 text-sm">
          {dayjs(t).format('MM-DD HH:mm')}
        </span>
      ),
    },
    {
      title: '操作',
      key: 'actions',
      width: 200,
      render: (_: unknown, record: KbDocument) => (
        <Space>
          <Tooltip title="下载原文">
            <Button
              type="text"
              size="small"
              icon={<DownloadOutlined />}
              onClick={() => handleDownload(record)}
              className="!text-gray-500 hover:!text-primary-400"
            />
          </Tooltip>
          {canWrite && <><Tooltip title="重建索引">
            <Button
              type="text"
              size="small"
              icon={<ReloadOutlined />}
              onClick={() => handleReindex(record.id)}
              disabled={record.status === 'PROCESSING'}
              className="!text-gray-500 hover:!text-primary-400"
            />
          </Tooltip>
          <Popconfirm
            title="确定删除该文档？"
            onConfirm={() => handleDelete(record.id)}
          >
            <Button
              type="text"
              size="small"
              icon={<DeleteOutlined />}
              danger
              className="hover:!text-red-400"
            />
          </Popconfirm></>}
        </Space>
      ),
    },
  ];

  return (
    <div className="space-y-6 animate-fade-in">
      <PageHeader
        title="文档管理"
        subtitle={`${library?.name || "知识库 #" + kbId} · ${canWrite ? "可维护" : "只读"}`}
        extra={
          <div className="flex items-center gap-2">
            <Button icon={<ArrowLeftOutlined />} onClick={() => navigate('/kb')}>返回</Button>
            {canWrite && <Upload {...uploadProps}>
              <Button type="primary" icon={<UploadOutlined />} loading={uploading}>上传文档</Button>
            </Upload>}
          </div>
        }
      />

      {/* Stats */}
      <div className="report-page-kpis">
        {[
          { label: '文档总数', value: documents.length },
          { label: '已完成', value: documents.filter((d) => d.status === 'DONE').length },
          { label: '处理中', value: documents.filter((d) => d.status === 'PROCESSING' || d.status === 'PENDING').length },
          { label: '总 Chunks', value: documents.reduce((s, d) => s + (d.chunkCount || 0), 0) },
        ].map((stat) => (
          <div key={stat.label} className="report-kpi">
            <div className="text-gray-500 text-xs">{stat.label}</div>
            <div className="report-kpi-value">
              {stat.value}
            </div>
          </div>
        ))}
      </div>

      <div className="glass-card p-3">
        <div className="filter-row">
          {citation && !loading && !loadFailed && citedDocument && <span role="status">
            {!sourceVersion ? '旧引用缺少版本记录，当前文件可能已更新。' :
              String(citedDocument.version)===sourceVersion ? '引用记录与当前文档版本一致 · v'+sourceVersion :
              '引用记录为 v'+sourceVersion+'，当前文件为 v'+citedDocument.version+'。请向知识库管理员核对旧版。'}
          </span>}
          {citation && <Button onClick={()=>{setParams({});setQuery('');}}>返回全部文档</Button>}
          {loadFailed && <span role="alert">文档读取失败，请刷新重试。</span>}
          {citation && !loading && !loadFailed && !matches.length && !query &&
            <span role="status">未找到引用文档，请联系知识库管理员核对来源是否已移除。</span>}
          <Input allowClear value={query} onChange={e => setQuery(e.target.value)} placeholder="搜索文件名" />
          <span role="status">匹配 {matches.length} 条</span>
          <Button loading={loading} onClick={fetchDocuments}>刷新</Button>
        </div>
        <Table key={query} scroll={{ x: 780 }}
          dataSource={matches}
          columns={columns}
          rowKey="id"
          loading={loading}
          pagination={{ pageSize: 12, showSizeChanger: false }}
          className="[&_.ant-table]:!bg-transparent"
        />
      </div>
    </div>
  );
}
