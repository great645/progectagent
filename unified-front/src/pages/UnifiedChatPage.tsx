import { useCallback, useEffect, useRef, useState } from 'react';
import { App, Button, Empty, Input, Select, Spin, Tag, Upload } from 'antd';
import { PlusOutlined, SendOutlined, DatabaseOutlined, MessageOutlined, PaperClipOutlined } from '@ant-design/icons';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import { conversationApi, kbApi } from '@/api';
import { consumeSse } from '@/api/sse';
import EChartsRenderer from '@/components/EChartsRenderer';
import { enterpriseApi } from '@/api/enterpriseApi';
import type { KnowledgeBase } from '@/types';
import { PageHeader } from '@/components/enterprise/EnterpriseUI';

type Mode = 'DOC' | 'DATA';

interface ConversationItem {
  id: string;
  mode: Mode;
  title?: string | null;
  messageCount: number;
  lastActiveAt: string;
  kbIds?: string | null;
}

interface UiMessage {
  id: string;
  role: 'user' | 'assistant';
  content: string;
  sources?: Array<Record<string, unknown>>;
  chart?: Record<string, unknown> | null;
  status?: 'streaming' | 'done' | 'error';
}

const PRESET_GROUPS: Array<{ title: string; items: string[] }> = [
  {
    title: '经营总览',
    items: [
      '查询2026年5月全公司六项指标：销售额、订单量、客单价、毛利率、退货率和目标达成率',
      '2026年5月目标达成率低于90%的大区有哪些？',
    ],
  },
  {
    title: '区域、产品与排名',
    items: [
      '2026年5月各大区销售额排名，并生成柱状图',
      '2026年5月销售额Top5产品及毛利率',
      '2026年5月各大区客单价和退货率对比',
    ],
  },
  {
    title: '趋势与对比',
    items: [
      '分析2025年12月至2026年5月的月度销售趋势，并生成折线图',
      '对比2026年5月和4月的销售额、客单价变化',
    ],
  },
  {
    title: '异常诊断',
    items: [
      '诊断2026年3月至5月的销售异常，分析华北区3月销售额下滑原因',
      '华南区2026年4月家用电器断供对销售有什么影响？',
    ],
  },
  {
    title: '文档与制度',
    items: [
      '销售手册中关于退货和售后政策的条款是什么？',
      '退货率超过10%时应该怎么处理？请给出制度依据',
    ],
  },
  {
    title: '数据 + 文档混合',
    items: [
      '结合销售手册和2026年5月数据，判断华东区退货率是否异常，并给出依据',
      '根据销售目标和当前达成率，给华东区一点经营建议',
    ],
  },
];

export default function UnifiedChatPage() {
  const { message: antMsg } = App.useApp();
  const [resolvedMode, setResolvedMode] = useState<Mode | null>(null);
  const [conversations, setConversations] = useState<ConversationItem[]>([]);
  const [activeId, setActiveId] = useState<string | null>(null);
  const [messages, setMessages] = useState<UiMessage[]>([]);
  const [input, setInput] = useState('');
  const [streaming, setStreaming] = useState(false);
  const [statusText, setStatusText] = useState('');
  const [kbList, setKbList] = useState<KnowledgeBase[]>([]);
  const [kbIds, setKbIds] = useState<number[]>([]);
  const [attachments, setAttachments] = useState<Array<{ name: string; text: string }>>([]);
  const [loadingConversations, setLoadingConversations] = useState(false);
  const [loadingMessages, setLoadingMessages] = useState(false);
  const scrollRef = useRef<HTMLDivElement>(null);
  const abortRef = useRef<AbortController | null>(null);

  const fetchConversations = useCallback(async () => {
    setLoadingConversations(true);
    try {
      const res = await conversationApi.list();
      if (res.data.code === 200) {
        setConversations((res.data.data as unknown as ConversationItem[]) || []);
      }
    } catch {
      // 静默失败，页面仍可新建对话
    } finally {
      setLoadingConversations(false);
    }
  }, []);

  useEffect(() => {
    fetchConversations();
    kbApi.list().then((res) => {
      if (res.data.code === 200) setKbList(res.data.data);
    }).catch(() => {});
  }, [fetchConversations]);

  useEffect(() => {
    scrollRef.current?.scrollTo({ top: scrollRef.current.scrollHeight, behavior: 'smooth' });
  }, [messages, statusText]);

  const openConversation = useCallback(async (conversation: ConversationItem) => {
    if (streaming) return;
    setActiveId(conversation.id);
    setResolvedMode(conversation.mode);
    setLoadingMessages(true);
    try {
      const res = await conversationApi.messages(conversation.id);
      if (res.data.code === 200) {
        const list: UiMessage[] = (res.data.data || []).map((m: any) => {
          let sources: Array<Record<string, unknown>> | undefined;
          let chart: Record<string, unknown> | null = null;
          try { if (m.sources) sources = JSON.parse(m.sources); } catch {}
          try { if (m.chart) chart = JSON.parse(m.chart); } catch {}
          return {
            id: `hist-${m.id}`,
            role: m.role === 'USER' ? 'user' : 'assistant',
            content: m.content,
            sources,
            chart,
            status: 'done',
          };
        });
        setMessages(list);
      }
    } catch {
      antMsg.error('加载会话消息失败');
    } finally {
      setLoadingMessages(false);
    }
  }, [streaming, antMsg]);

  const newConversation = useCallback(() => {
    if (streaming) return;
    setActiveId(null);
    setMessages([]);
    setStatusText('');
    setResolvedMode(null);
  }, [streaming]);

  const patchLastAssistant = useCallback((patch: Partial<UiMessage>) => {
    setMessages((prev) => {
      const next = [...prev];
      for (let i = next.length - 1; i >= 0; i--) {
        if (next[i].role === 'assistant') {
          next[i] = { ...next[i], ...patch };
          break;
        }
      }
      return next;
    });
  }, []);

  const handleAttachment = useCallback(async (file: File) => {
    try {
      const res = await enterpriseApi.uploadAttachment(file);
      const data = res.data.data;
      setAttachments((prev) => [...prev, { name: data.name, text: data.text }]);
      antMsg.success(`已解析附件：${data.name}`);
    } catch {
      antMsg.error('附件解析失败，请检查文件格式或模型服务');
    }
  }, [antMsg]);

  const send = useCallback(async (preset?: string) => {
    const question = (preset ?? input).trim();
    if ((!question && attachments.length === 0) || streaming) return;
    const attachmentContext = attachments
      .map((a) => `\n\n【附件：${a.name}】\n${a.text}`)
      .join('');
    const fullQuestion = (question || '请分析附件内容') + attachmentContext;

    const userMsg: UiMessage = {
      id: `user-${Date.now()}`,
      role: 'user',
      content: question || '请分析附件内容',
      status: 'done',
    };
    const assistantMsg: UiMessage = {
      id: `ai-${Date.now()}`,
      role: 'assistant',
      content: '',
      status: 'streaming',
    };
    setMessages((prev) => [...prev, userMsg, assistantMsg]);
    if (!preset) setInput('');
    setAttachments([]);
    setStreaming(true);
    setStatusText('正在理解问题并选择数据源...');

    const token = localStorage.getItem('token');
    const abort = new AbortController();
    abortRef.current = abort;
    let answer = '';
    let latestSources: Array<Record<string, unknown>> = [];

    try {
      const response = await fetch('/api/v1/chat/stream', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${token}`,
        },
        body: JSON.stringify({
          conversationId: activeId || undefined,
          question: fullQuestion,
          kbIds: kbIds.length > 0 ? kbIds : undefined,
        }),
        signal: abort.signal,
      });

      if (response.status === 401) {
        localStorage.removeItem('token');
        localStorage.removeItem('user');
        window.location.href = '/login';
        return;
      }
      if (!response.ok || !response.body) {
        throw new Error(`HTTP ${response.status}`);
      }

      await consumeSse(response, ({ event, data }) => {
        if (event === 'meta') {
          try {
            const parsed = JSON.parse(data);
            if (parsed.conversationId) setActiveId(parsed.conversationId);
            if (parsed.mode === 'DOC' || parsed.mode === 'DATA') setResolvedMode(parsed.mode);
          } catch {}
          return;
        }
        if (event === 'status') {
          try {
            const parsed = JSON.parse(data);
            if (parsed.type === 'RETRIEVING') setStatusText('正在检索知识库...');
            else if (parsed.type === 'ANALYZING') setStatusText('正在分析数据...');
            else if (parsed.type === 'GENERATING') setStatusText('');
          } catch {}
          return;
        }
        if (event === 'token') {
          answer += data;
          patchLastAssistant({ content: answer });
          return;
        }
        if (event === 'sources') {
          try {
            const parsed = JSON.parse(data);
            if (Array.isArray(parsed)) latestSources = parsed;
          } catch {}
          return;
        }
        if (event === 'chart') {
          try {
            const parsed = JSON.parse(data);
            if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
              patchLastAssistant({ chart: parsed });
            }
          } catch {}
          return;
        }
        if (event === 'done') {
          patchLastAssistant({
            status: 'done',
            sources: latestSources.length > 0 ? latestSources : undefined,
          });
          return;
        }
        if (event === 'error') {
          let errorMessage = '生成失败，请稍后重试。';
          try {
            const parsed = JSON.parse(data);
            if (parsed.message) errorMessage = parsed.message;
          } catch {}
          patchLastAssistant({ content: answer || errorMessage, status: 'error' });
        }
      });
    } catch (err: any) {
      if (err.name !== 'AbortError') {
        patchLastAssistant({ content: answer || '请求失败，请检查后端服务。', status: 'error' });
      }
    } finally {
      setStreaming(false);
      setStatusText('');
      abortRef.current = null;
      fetchConversations();
    }
  }, [input, streaming, kbIds, activeId, antMsg, patchLastAssistant, fetchConversations, setInput, attachments]);

  const renderSources = (sources?: Array<Record<string, unknown>>) => {
    if (!sources || sources.length === 0) return null;
    return (
      <div className="mt-3 flex flex-wrap gap-2">
        {sources.map((s, idx) => (
          <Tag key={idx} color="blue" className="!m-0 text-xs">
            {String(s.docName || s.sectionTitle || `来源${idx + 1}`)}
            {s.pageNum ? ` · p.${String(s.pageNum)}` : ''}
          </Tag>
        ))}
      </div>
    );
  };

  return (
    <>
      <PageHeader
        title="智能经营助手"
        subtitle="文档问答 + 经营数据问答，按角色自动路由并保留来源"
      />
      <div className="flex h-[calc(100vh-278px)] min-h-[560px] bg-gray-50">
      <aside className="w-72 shrink-0 border-r border-gray-200 bg-white flex flex-col">
        <div className="p-3 border-b border-gray-100">
          <Button type="primary" block icon={<PlusOutlined />} onClick={newConversation} disabled={streaming}>
            新建对话
          </Button>
        </div>
        <div className="flex-1 overflow-y-auto p-2">
          {loadingConversations ? (
            <div className="flex justify-center py-6"><Spin /></div>
          ) : conversations.length === 0 ? (
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有会话" className="mt-8" />
          ) : (
            conversations.map((c) => (
              <button
                key={c.id}
                onClick={() => openConversation(c)}
                className={`w-full text-left px-3 py-2 rounded-lg mb-1 transition-colors ${
                  activeId === c.id ? 'bg-indigo-50 text-indigo-700' : 'hover:bg-gray-50 text-gray-700'
                }`}
              >
                <div className="flex items-center gap-2">
                  {c.mode === 'DOC' ? <MessageOutlined /> : <DatabaseOutlined />}
                  <span className="truncate flex-1 text-sm">{c.title || '未命名会话'}</span>
                  <span className="text-[10px] text-gray-400">{c.mode}</span>
                </div>
                <div className="text-[11px] text-gray-400 mt-0.5">
                  {c.messageCount} 条消息
                </div>
              </button>
            ))
          )}
        </div>
      </aside>

      <section className="flex-1 flex flex-col min-w-0">
        <header className="px-5 py-3 border-b border-gray-200 bg-white flex items-center gap-3">
          <Tag color={resolvedMode === 'DOC' ? 'blue' : resolvedMode === 'DATA' ? 'cyan' : 'default'}>
            {resolvedMode === 'DOC' ? '文档问答' : resolvedMode === 'DATA' ? '数据问数' : '自动路由'}
          </Tag>
          <Select
            mode="multiple"
            className="min-w-[280px]"
            placeholder="可选：限定知识库（不选自动选择可访问库）"
            value={kbIds}
            onChange={setKbIds}
            options={kbList.map((kb) => ({ label: kb.name, value: kb.id }))}
            maxTagCount={2}
            allowClear
          />
          <span className="ml-auto text-xs text-gray-400">{statusText}</span>
        </header>

        <div ref={scrollRef} className="flex-1 overflow-y-auto px-5 py-4 space-y-4">
          {loadingMessages ? (
            <div className="flex justify-center py-10"><Spin /></div>
          ) : messages.length === 0 ? (
            <div className="max-w-4xl mx-auto py-6">
              <div className="text-center mb-6">
                <div className="text-xl font-semibold text-gray-700">今天想先看哪一块？</div>
                <div className="text-sm text-gray-400 mt-1">
                  直接提问，系统会自动选择文档或数据；也可以点下面的预设问题
                </div>
              </div>
              {PRESET_GROUPS.map((group) => (
                <div key={group.title} className="mb-4">
                  <div className="text-xs font-medium text-gray-400 mb-2">{group.title}</div>
                  <div className="flex flex-wrap gap-2">
                    {group.items.map((question) => (
                      <Button
                        key={question}
                        size="small"
                        disabled={streaming}
                        onClick={() => send(question)}
                        className="!h-auto !py-2 !px-3 !text-left !whitespace-normal"
                        style={{ maxWidth: '100%' }}
                      >
                        {question}
                      </Button>
                    ))}
                  </div>
                </div>
              ))}
            </div>
          ) : (
            messages.map((m) => (
              <div key={m.id} className={`flex ${m.role === 'user' ? 'justify-end' : 'justify-start'}`}>
                <div
                  className={`max-w-[85%] rounded-2xl px-4 py-3 ${
                    m.role === 'user'
                      ? 'bg-indigo-600 text-white'
                      : 'bg-white border border-gray-200 text-gray-800'
                  }`}
                >
                  {m.role === 'user' ? (
                    <div className="whitespace-pre-wrap text-sm">{m.content}</div>
                  ) : (
                    <>
                      {m.content ? (
                        <div className="prose prose-sm max-w-none prose-slate">
                          <ReactMarkdown remarkPlugins={[remarkGfm]}>{m.content}</ReactMarkdown>
                        </div>
                      ) : (
                        <span className="text-gray-400 text-sm">{statusText || '正在生成...'}</span>
                      )}
                      {renderSources(m.sources)}
                      {m.chart && <EChartsRenderer option={m.chart} />}
                      {m.status === 'error' && <div className="text-red-500 text-xs mt-2">生成失败</div>}
                    </>
                  )}
                </div>
              </div>
            ))
          )}
        </div>

        <div className="p-4 border-t border-gray-200 bg-white">
          {attachments.length > 0 && (
            <div className="flex flex-wrap gap-2 mb-2">
              {attachments.map((a, i) => (
                <Tag
                  key={`${a.name}-${i}`}
                  closable
                  onClose={() => setAttachments((prev) => prev.filter((_, idx) => idx !== i))}
                  color="blue"
                >
                  {a.name}
                </Tag>
              ))}
            </div>
          )}
          <Input.TextArea
            value={input}
            onChange={(e) => setInput(e.target.value)}
            placeholder="问文档或销售数据；也可以上传 PDF / Word / Excel / 图片后提问"
            autoSize={{ minRows: 1, maxRows: 5 }}
            onPressEnter={(e) => {
              if (!e.shiftKey) {
                e.preventDefault();
                send();
              }
            }}
            disabled={streaming}
          />
          <div className="flex items-center justify-end gap-2 mt-2">
            <Upload
              accept=".pdf,.docx,.xlsx,.xls,.csv,.txt,.md,.png,.jpg,.jpeg,.webp,.gif"
              showUploadList={false}
              beforeUpload={(file) => {
                void handleAttachment(file as File);
                return false;
              }}
              disabled={streaming}
            >
              <Button icon={<PaperClipOutlined />} disabled={streaming}>附件</Button>
            </Upload>
            <Button type="primary" icon={<SendOutlined />} loading={streaming} onClick={() => send()}>
              发送
            </Button>
          </div>
        </div>
      </section>
      </div>
    </>
  );
}
