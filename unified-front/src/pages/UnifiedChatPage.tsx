import { Link } from 'react-router-dom';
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
import { useAuthStore } from '@/store/useAuthStore';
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

function presets(role: string) {
  const common = { title: '制度与流程', items: [
    '请假需要哪些材料，审批通过后还需要办理什么手续？请引用制度原文。',
    '报销应提供哪些凭证？请列明制度名称、适用范围和条款。',
  ] };
  const items: Record<string, string[]> = {
    HR: ['员工入职需要核实哪些档案和账号信息？请给出制度依据。'],
    DEPT_MANAGER: ['审核部门请假申请时要核对哪些事项？'],
    FINANCE: ['采购单、入库单与发票不一致时，应如何核对与处理？'],
    SUPPLY_CHAIN: ['物料批次未放行时应如何处置？请列出操作依据。'],
  };
  const sales = role.startsWith('SALES_') || ['MANAGEMENT', 'ADMIN'].includes(role);
  const questions = sales ? ['请列出我有权查看的上月销售额和目标达成率，并注明统计期间与范围。',
    '客户申请退货时需要哪些凭证和审核步骤？'] : items[role];
  return questions ? [{ title: '岗位常用问题', items: questions }, common] : [common];
}

export default function UnifiedChatPage() {
  const { message: antMsg } = App.useApp();
  const role = useAuthStore(s => s.user?.role || '');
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
  const [historyFailed, setHistoryFailed] = useState(false);
  const [librariesFailed, setLibrariesFailed] = useState(false);
  const [loadingMessages, setLoadingMessages] = useState(false);
  const scrollRef = useRef<HTMLDivElement>(null);
  const abortRef = useRef<AbortController | null>(null);

  const fetchConversations = useCallback(async () => {
    setLoadingConversations(true);
    setHistoryFailed(false);
    try {
      const res = await conversationApi.list();
      if (res.data.code === 200) {
        setConversations((res.data.data as unknown as ConversationItem[]) || []);
      }
    } catch {
      setHistoryFailed(true);
    } finally {
      setLoadingConversations(false);
    }
  }, []);

  useEffect(() => {
    fetchConversations();
    kbApi.list().then((res) => {
      if (res.data.code === 200) setKbList(res.data.data);
    }).catch(() => setLibrariesFailed(true));
  }, [fetchConversations]);

  useEffect(() => {
    scrollRef.current?.scrollTo({ top: scrollRef.current.scrollHeight, behavior: 'smooth' });
  }, [messages, statusText]);

  const openConversation = useCallback(async (conversation: ConversationItem) => {
    if (streaming || loadingMessages) return;
    if (attachments.length || input.trim()) {
      antMsg.info('请先处理当前输入或移除附件，再切换会话。');
      return;
    }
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
        let ids: number[] = [];
        try {
          const saved = JSON.parse(conversation.kbIds || '[]');
          if (Array.isArray(saved)) ids = saved.map(Number).filter(Number.isSafeInteger);
        } catch { /* A legacy conversation may have no stored scope. */ }
        setKbIds(ids);
        setActiveId(conversation.id);
        setResolvedMode(conversation.mode);
        setMessages(list);
      }
    } catch (err: any) {
      setMessages([]);
      setActiveId(null);
      setKbIds([]);
      antMsg.error(err?.response?.data?.message || '加载会话消息失败，请重新选择会话重试');
    } finally {
      setLoadingMessages(false);
    }
  }, [streaming, loadingMessages, antMsg, input, attachments]);

  const newConversation = useCallback(() => {
    if (streaming) return;
    setActiveId(null);
    setKbIds([]);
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

  const send = useCallback(async () => {
    const question = input.trim();
    if ((!question && attachments.length === 0) || streaming || loadingMessages) return;
    const attachmentContext = attachments
      .map((a) => `\n\n【附件：${a.name}】\n${a.text}`)
      .join('');
    const fullQuestion = (question || '请分析附件内容') + attachmentContext;

    let ended = false;
    const recover = () => {
      ended = true;
      setInput(value => value || question);
      setAttachments(value => value.length ? value : attachments);
    };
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
    setInput('');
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
        if (ended) return;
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
          ended = true;
          patchLastAssistant({
            status: 'done',
            sources: latestSources.length > 0 ? latestSources : undefined,
          });
          return;
        }
        if (event === 'error') {
          recover();
          let errorMessage = '生成失败，请稍后重试。';
          try {
            const parsed = JSON.parse(data);
            if (parsed.message) errorMessage = parsed.message;
          } catch {}
          patchLastAssistant({ content: answer || errorMessage, status: 'error' });
        }
      });
      if (!ended) throw new Error('响应中断');
    } catch {
      if (!ended) {
        recover();
        patchLastAssistant({ content: answer || '请求失败，请检查后端服务。', status: 'error' });
      }
    } finally {
      setStreaming(false);
      setStatusText('');
      abortRef.current = null;
      fetchConversations();
    }
  }, [input, streaming, loadingMessages, kbIds, activeId, antMsg, patchLastAssistant, fetchConversations, setInput, attachments]);

  const renderSources = (sources?: Array<Record<string, unknown>>) => {
    if (!sources || sources.length === 0) return null;
    return (
      <div className="mt-3 flex flex-wrap gap-2">
        {sources.map((s, idx) => (
          <details key={idx} className="text-xs">
            <summary className="cursor-pointer text-teal-700">
            {String(s.docName || s.sectionTitle || `来源${idx + 1}`)}
            {s.pageNum ? ` · p.${String(s.pageNum)}` : ''}
            </summary>
            <div className="mt-1 whitespace-pre-wrap break-words">{String(s.sectionTitle || '')} {String(s.excerpt || s.snippet || s.content || s.text || '未返回原文片段，请按标题和页码核对原文。')}</div>
            {Number.isSafeInteger(s.kbId) && Number.isSafeInteger(s.docId) &&
              <Link to={'/kb/' + s.kbId + '/documents?document=' + s.docId + (Number.isSafeInteger(s.documentVersion) ? '&version=' + s.documentVersion : '')}>核对来源文档</Link>}
          </details>
        ))}
      </div>
    );
  };

  return (
    <>
      <PageHeader
        title="智能经营助手"
        subtitle="输入经营问题或选择知识库检索文档，回答后可核对来源"
      />
      <div className="chat-layout">
      <aside className="w-72 shrink-0 border-r border-gray-200 bg-white flex flex-col">
        <div className="p-3 border-b border-gray-100">
          <Button type="primary" block icon={<PlusOutlined />} onClick={newConversation} disabled={streaming || loadingMessages}>
            新建对话
          </Button>
        </div>
        <div className="flex-1 overflow-y-auto p-2">
          {loadingConversations ? (
            <div className="flex justify-center py-6"><Spin /></div>
          ) : historyFailed ? (
            <div role="alert">会话历史读取失败<Button type="link" onClick={fetchConversations}>重试</Button></div>
          ) : conversations.length === 0 ? (
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有会话" className="mt-8" />
          ) : (
            conversations.map((c) => (
              <button
                key={c.id}
                onClick={() => openConversation(c)}
                className={`w-full text-left px-3 py-2 rounded-lg mb-1 transition-colors ${
                  activeId === c.id ? 'bg-teal-50 text-teal-700' : 'hover:bg-gray-50 text-gray-700'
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

      <section className="flex-1 flex flex-col min-w-0 min-h-0">
        <header className="px-5 py-3 border-b border-gray-200 bg-white flex items-center gap-3">
          <Tag color={resolvedMode === 'DOC' ? 'blue' : resolvedMode === 'DATA' ? 'cyan' : 'default'}>
            {resolvedMode === 'DOC' ? '文档问答' : resolvedMode === 'DATA' ? '数据问数' : '自动路由'}
          </Tag>
          <Select
            mode="multiple"
            disabled={!!activeId || loadingMessages || streaming || librariesFailed}
            className="w-full sm:w-80"
            placeholder={librariesFailed ? '知识库未加载，请刷新' : activeId ? '沿用本会话范围，切换请新建对话' : '可选知识库，默认检索可访问范围'}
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
                  选择预设问题填入输入框，核对内容后发送。
                </div>
              </div>
              {presets(role).map((group) => (
                <div key={group.title} className="mb-4">
                  <div className="text-xs font-medium text-gray-400 mb-2">{group.title}</div>
                  <div className="flex flex-wrap gap-2">
                    {group.items.map((question) => (
                      <Button
                        key={question}
                        size="small"
                        disabled={streaming || loadingMessages}
                        onClick={() => setInput(question)}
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
                      ? 'bg-teal-600 text-white'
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
                      {m.status === 'error' && <div className="text-red-600 text-xs mt-2" role="alert"><span>生成失败</span> · 内容可能不完整，请核对输入后手动重试。</div>}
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
              if (!e.shiftKey && !e.nativeEvent.isComposing) {
                e.preventDefault();
                send();
              }
            }}
            disabled={streaming || loadingMessages}
          />
          <div className="flex flex-wrap items-center justify-end gap-2 mt-2">
            <span className="mr-auto text-xs text-slate-500 hidden sm:block">Enter 发送 · Shift + Enter 换行</span>
            <Upload
              accept=".pdf,.docx,.xlsx,.xls,.csv,.txt,.md,.png,.jpg,.jpeg,.webp,.gif"
              showUploadList={false}
              beforeUpload={(file) => {
                void handleAttachment(file as File);
                return false;
              }}
              disabled={streaming || loadingMessages}
            >
              <Button icon={<PaperClipOutlined />} disabled={streaming || loadingMessages}>附件</Button>
            </Upload>
            <Button type="primary" icon={<SendOutlined />} disabled={loadingMessages || (!input.trim() && !attachments.length)} loading={streaming} onClick={() => send()}>
              发送
            </Button>
          </div>
        </div>
      </section>
      </div>
    </>
  );
}
