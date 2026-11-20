import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { App, Button, Empty, Input, Segmented, Select, Spin, Tag } from 'antd';
import { PlusOutlined, SendOutlined, DatabaseOutlined, MessageOutlined } from '@ant-design/icons';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import { conversationApi, kbApi } from '@/api';
import { consumeSse } from '@/api/sse';
import EChartsRenderer from '@/components/EChartsRenderer';
import { useAuthStore } from '@/store/useAuthStore';
import type { KnowledgeBase } from '@/types';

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

const isSalesRole = (role?: string | null) => !!role && role.startsWith('SALES_');

export default function UnifiedChatPage() {
  const { message: antMsg } = App.useApp();
  const role = useAuthStore((s) => s.user?.role);
  const salesOnly = isSalesRole(role);

  const initialMode: Mode = (() => {
    const q = new URLSearchParams(window.location.search).get('mode');
    if (q === 'DOC' || q === 'DATA') return q;
    return salesOnly ? 'DATA' : 'DOC';
  })();

  const [mode, setMode] = useState<Mode>(initialMode);
  const [conversations, setConversations] = useState<ConversationItem[]>([]);
  const [activeId, setActiveId] = useState<string | null>(null);
  const [messages, setMessages] = useState<UiMessage[]>([]);
  const [input, setInput] = useState('');
  const [streaming, setStreaming] = useState(false);
  const [statusText, setStatusText] = useState('');
  const [kbList, setKbList] = useState<KnowledgeBase[]>([]);
  const [kbIds, setKbIds] = useState<number[]>([]);
  const [loadingConversations, setLoadingConversations] = useState(false);
  const [loadingMessages, setLoadingMessages] = useState(false);
  const scrollRef = useRef<HTMLDivElement>(null);
  const abortRef = useRef<AbortController | null>(null);

  const modeOptions = useMemo(() => {
    if (salesOnly) return [{ label: '数据问数', value: 'DATA' }];
    if (role === 'ADMIN') {
      return [
        { label: '文档问答', value: 'DOC' },
        { label: '数据问数', value: 'DATA' },
      ];
    }
    if (role === 'MEMBER') return [{ label: '文档问答', value: 'DOC' }];
    return [
      { label: '文档问答', value: 'DOC' },
      { label: '数据问数', value: 'DATA' },
    ];
  }, [role, salesOnly]);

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
    setMode(conversation.mode);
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

  const send = useCallback(async () => {
    const question = input.trim();
    if (!question || streaming) return;
    if (mode === 'DOC' && kbIds.length === 0) {
      antMsg.warning('请先选择至少一个知识库');
      return;
    }

    const userMsg: UiMessage = {
      id: `user-${Date.now()}`,
      role: 'user',
      content: question,
      status: 'done',
    };
    const assistantMsg: UiMessage = {
      id: `ai-${Date.now()}`,
      role: 'assistant',
      content: '',
      status: 'streaming',
    };
    setMessages((prev) => [...prev, userMsg, assistantMsg]);
    setInput('');
    setStreaming(true);
    setStatusText(mode === 'DOC' ? '正在检索知识库...' : '正在分析数据...');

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
          mode,
          conversationId: activeId || undefined,
          question,
          kbIds: mode === 'DOC' ? kbIds : undefined,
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
  }, [input, streaming, mode, kbIds, activeId, antMsg, patchLastAssistant, fetchConversations]);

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
    <div className="flex h-[calc(100vh-64px)] bg-gray-50">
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
          <Segmented
            value={mode}
            options={modeOptions}
            onChange={(v) => {
              if (streaming) return;
              setMode(v as Mode);
              setActiveId(null);
              setMessages([]);
            }}
          />
          {mode === 'DOC' && (
            <Select
              mode="multiple"
              className="min-w-[280px]"
              placeholder="选择知识库"
              value={kbIds}
              onChange={setKbIds}
              options={kbList.map((kb) => ({ label: kb.name, value: kb.id }))}
              maxTagCount={2}
            />
          )}
          <span className="ml-auto text-xs text-gray-400">{statusText}</span>
        </header>

        <div ref={scrollRef} className="flex-1 overflow-y-auto px-5 py-4 space-y-4">
          {loadingMessages ? (
            <div className="flex justify-center py-10"><Spin /></div>
          ) : messages.length === 0 ? (
            <div className="h-full flex items-center justify-center text-gray-400">
              <Empty
                image={Empty.PRESENTED_IMAGE_SIMPLE}
                description={mode === 'DOC' ? '选择知识库后开始提问' : '试试问：本月销售额 / 本大区 Top5'}
              />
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
          <Input.TextArea
            value={input}
            onChange={(e) => setInput(e.target.value)}
            placeholder={mode === 'DOC' ? '向知识库提问...' : '问销售数据，例如：本大区近 6 个月趋势'}
            autoSize={{ minRows: 1, maxRows: 5 }}
            onPressEnter={(e) => {
              if (!e.shiftKey) {
                e.preventDefault();
                send();
              }
            }}
            disabled={streaming}
          />
          <div className="flex justify-end mt-2">
            <Button type="primary" icon={<SendOutlined />} loading={streaming} onClick={send}>
              发送
            </Button>
          </div>
        </div>
      </section>
    </div>
  );
}
