import { useState, useRef, useEffect, useCallback } from 'react';
import { Input, Button, Tag, App, Tooltip, Spin } from 'antd';
import {
  SendOutlined,
  PlusOutlined,
  DeleteOutlined,
  RobotOutlined,
  UserOutlined,
  LineChartOutlined,
  PauseCircleOutlined,
  ClearOutlined,
  MessageOutlined,
} from '@ant-design/icons';
import ReactMarkdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import rehypeRaw from 'rehype-raw';
import EChartsRenderer from '@/components/EChartsRenderer';
import { useSalesChatStore } from '@/store/useSalesChatStore';
import { salesAgentApi } from '@/api/salesApi';
import type { SalesChatMessage } from '@/types/sales';
import type { QuickQuestion } from '@/api/salesApi';

// 默认快捷提问（API 加载前使用）
const DEFAULT_SIDEBAR: QuickQuestion[] = [
  { icon: '📊', text: '本月销售汇总' },
  { icon: '📈', text: '近6个月销售趋势' },
  { icon: '🏆', text: 'Top5销售员' },
  { icon: '⚠️', text: '有没有数据异常' },
];
const DEFAULT_WELCOME: QuickQuestion[] = [
  { icon: '📊', text: '本月销售汇总' },
  { icon: '📈', text: '近6个月销售趋势，画折线图' },
  { icon: '⚠️', text: '最近有没有异常' },
  { icon: '💡', text: '最畅销产品Top10' },
];

export default function SalesChatPage() {
  const [inputValue, setInputValue] = useState('');
  const messagesEndRef = useRef<HTMLDivElement>(null);
  const { message: antMsg } = App.useApp();

  // 角色专属快捷提问
  const [sidebarQuestions, setSidebarQuestions] = useState<QuickQuestion[]>(DEFAULT_SIDEBAR);
  const [welcomeCards, setWelcomeCards] = useState<QuickQuestion[]>(DEFAULT_WELCOME);

  const {
    sessions,
    activeSessionId,
    isStreaming,
    salesUser,
    createSession,
    deleteSession,
    switchSession,
    sendMessage,
    stopStreaming,
    clearChatData,
  } = useSalesChatStore();

  // 根据角色加载快捷提问
  useEffect(() => {
    if (!salesUser) return;
    let cancelled = false;
    salesAgentApi.quickQuestions()
      .then((res) => {
        if (cancelled) return;
        const data = res.data;
        if (data.sidebar?.length) setSidebarQuestions(data.sidebar);
        if (data.welcome?.length) setWelcomeCards(data.welcome);
      })
      .catch(() => {
        // 加载失败使用默认值
      });
    return () => { cancelled = true; };
  }, [salesUser]);

  const activeSession = sessions.find((s) => s.id === activeSessionId) || null;

  // 防御性校验：确保聊天数据属于当前登录用户
  // 如果 localStorage 中的 sales-user 与 store 中的 salesUser 不一致，
  // 说明数据可能被篡改或过期，清除聊天数据
  useEffect(() => {
    try {
      const raw = localStorage.getItem('sales-user');
      const storedUser = raw && raw !== 'undefined' ? JSON.parse(raw) : null;
      if (storedUser && salesUser && storedUser.username !== salesUser.username) {
        // 数据不一致，清除聊天数据防止越权
        clearChatData();
      }
    } catch {
      // ignore
    }
  }, [salesUser, clearChatData]);

  useEffect(() => {
    messagesEndRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [activeSession?.messages]);

  const handleSend = useCallback(async () => {
    const text = inputValue.trim();
    if (!text || isStreaming) return;
    setInputValue('');
    await sendMessage(text);
  }, [inputValue, isStreaming, sendMessage]);

  const handleQuickSend = useCallback(
    (text: string) => {
      if (isStreaming) return;
      sendMessage(text);
    },
    [isStreaming, sendMessage],
  );

  const handleKeyDown = (e: React.KeyboardEvent) => {
    if (e.key === 'Enter' && !e.shiftKey) {
      e.preventDefault();
      handleSend();
    }
  };

  const handleNewChat = useCallback(() => {
    if (isStreaming) return;
    createSession();
  }, [isStreaming, createSession]);

  const handleDeleteSession = useCallback(
    (sessionId: string) => {
      deleteSession(sessionId);
    },
    [deleteSession],
  );

  const handleClearMemory = useCallback(async () => {
    if (!activeSessionId) return;
    try {
      await salesAgentApi.clearSession(activeSessionId);
      antMsg.success('对话记忆已清空');
    } catch {
      antMsg.error('清空失败');
    }
  }, [activeSessionId, antMsg]);

  const userInitial = salesUser?.username?.slice(-1) || '我';

  return (
    <div className="h-full flex gap-4">
      {/* Left sidebar - session list */}
      <div className="w-64 flex-shrink-0 flex flex-col glass-card p-0 overflow-hidden">
        <div className="p-3 border-b border-gray-100 flex items-center justify-between">
          <span className="text-sm font-semibold flex items-center gap-1.5">
            <LineChartOutlined style={{ color: '#4f46e5' }} /> 历史对话
          </span>
          <Tooltip title="新对话">
            <Button
              type="text"
              size="small"
              icon={<PlusOutlined />}
              onClick={handleNewChat}
              className="!text-primary-500"
            />
          </Tooltip>
        </div>
        <div className="flex-1 overflow-auto p-2 space-y-1">
          {sessions.length === 0 ? (
            <div className="text-center text-xs text-gray-400 py-8">暂无对话记录</div>
          ) : (
            sessions.map((s) => (
              <div
                key={s.id}
                onClick={() => switchSession(s.id)}
                className={`px-3 py-2.5 rounded-lg cursor-pointer transition-all text-sm group flex items-center gap-1.5 ${
                  activeSessionId === s.id
                    ? 'bg-primary-50 text-primary-700 border border-primary-200'
                    : 'hover:bg-gray-50 text-gray-600'
                }`}
              >
                <MessageOutlined className="text-xs flex-shrink-0" />
                <span className="truncate flex-1">{s.title}</span>
                <Button
                  type="text"
                  size="small"
                  icon={<DeleteOutlined />}
                  onClick={(e) => {
                    e.stopPropagation();
                    handleDeleteSession(s.id);
                  }}
                  className="!text-gray-400 hover:!text-red-400 opacity-0 group-hover:opacity-100 transition-opacity !p-0 !w-5 !h-5"
                />
              </div>
            ))
          )}
        </div>

        {/* Quick questions */}
        <div className="border-t border-gray-100 p-2 space-y-0.5">
          <div className="text-[10px] text-gray-400 uppercase tracking-wider px-2 py-1 font-semibold">
            快捷提问
          </div>
          {sidebarQuestions.map((q) => (
            <div
              key={q.text}
              onClick={() => handleQuickSend(q.text)}
              className="px-2 py-1.5 rounded-md cursor-pointer hover:bg-gray-50 text-gray-500 text-xs flex items-center gap-2 transition-colors"
            >
              <span>{q.icon}</span>
              <span className="truncate">{q.text}</span>
            </div>
          ))}
        </div>

        {/* User info */}
        <div className="border-t border-gray-100 p-3 flex items-center gap-2">
          <div className="w-8 h-8 rounded-full bg-gradient-to-br from-cyan-500 to-cyan-700 flex items-center justify-center text-white text-xs font-bold flex-shrink-0">
            {userInitial}
          </div>
          <div className="flex-1 min-w-0">
            <div className="text-sm font-medium text-gray-800 truncate">
              {salesUser?.username || '未登录'}
            </div>
            <div className="text-[10px] text-gray-400">
              {salesUser?.role === 'DIRECTOR'
                ? '总监'
                : salesUser?.role === 'SALES_MANAGER'
                  ? '大区经理'
                  : '销售代表'}
            </div>
          </div>
        </div>
      </div>

      {/* Right main chat area */}
      <div className="flex-1 flex flex-col min-w-0">
        {/* Header */}
        <div className="glass-card p-4 mb-4 flex items-center justify-between">
          <div className="flex items-center gap-3">
            <div className="w-10 h-10 rounded-xl bg-gradient-to-br from-primary-500 to-purple-600 flex items-center justify-center">
              <RobotOutlined className="text-white text-lg" />
            </div>
            <div>
              <h2 className="text-base font-bold text-gray-800">销售数据分析助手</h2>
              <p className="text-xs text-gray-400">基于 LangChain4j · 通义千问</p>
            </div>
          </div>
          <div className="flex items-center gap-2">
            {isStreaming && (
              <Tag color="processing" className="animate-pulse">
                AI 思考中...
              </Tag>
            )}
            {activeSession && (
              <Tooltip title="清空对话记忆">
                <Button
                  size="small"
                  icon={<ClearOutlined />}
                  onClick={handleClearMemory}
                  className="!border-gray-200 !text-gray-500"
                >
                  清空记忆
                </Button>
              </Tooltip>
            )}
          </div>
        </div>

        {/* Messages area */}
        <div className="flex-1 overflow-auto pr-2 space-y-4 mb-4">
          {!activeSession || activeSession.messages.length === 0 ? (
            <div className="h-full flex items-center justify-center">
              <div className="text-center animate-fade-in">
                <div className="inline-flex items-center justify-center w-20 h-20 rounded-2xl bg-gradient-to-br from-primary-100 to-purple-100 mb-6 border border-primary-200">
                  <span className="text-4xl">📊</span>
                </div>
                <h2 className="text-2xl font-bold gradient-text mb-3">
                  你好，{salesUser?.username || '用户'} 👋
                </h2>
                <p className="text-gray-500 max-w-md mx-auto mb-8">
                  我是你的专属 AI 销售数据分析助手，可以帮你查询销售数据、生成图表、发现异常。
                </p>
                <div className="grid grid-cols-2 gap-3 max-w-lg mx-auto">
                  {welcomeCards.map((card) => (
                    <div
                      key={card.text}
                      onClick={() => handleQuickSend(card.text)}
                      className="glass-card p-4 cursor-pointer hover:border-primary-300 hover:bg-primary-50/50 transition-all text-left group"
                    >
                      <div className="text-2xl mb-2">{card.icon}</div>
                      <div className="text-sm text-gray-600 group-hover:text-primary-600 font-medium">
                        {card.text}
                      </div>
                    </div>
                  ))}
                </div>
              </div>
            </div>
          ) : (
            activeSession.messages.map((msg) => (
              <SalesMessageBubble key={msg.id} msg={msg} />
            ))
          )}
          <div ref={messagesEndRef} />
        </div>

        {/* Input area */}
        <div className="glass-card p-4">
          <div className="flex gap-3 items-end">
            <Input.TextArea
              value={inputValue}
              onChange={(e) => setInputValue(e.target.value)}
              onKeyDown={handleKeyDown}
              placeholder="问我关于销售数据的任何问题… (Enter 发送, Shift+Enter 换行)"
              autoSize={{ minRows: 1, maxRows: 5 }}
              disabled={isStreaming}
              className="!bg-gray-50 !border-gray-200"
            />
            {isStreaming ? (
              <Button
                danger
                type="primary"
                icon={<PauseCircleOutlined />}
                onClick={stopStreaming}
                className="h-10 w-10 flex-shrink-0"
              />
            ) : (
              <Button
                type="primary"
                icon={<SendOutlined />}
                onClick={handleSend}
                disabled={!inputValue.trim()}
                className="h-10 w-10 flex-shrink-0 !bg-gradient-to-r !from-primary-600 !to-primary-500 !border-none"
              />
            )}
          </div>
          <p className="text-center text-[11px] text-gray-400 mt-2">
            AI 可能产生错误，重要决策请以实际数据为准
          </p>
        </div>
      </div>
    </div>
  );
}

function SalesMessageBubble({ msg }: { msg: SalesChatMessage }) {
  const isUser = msg.role === 'user';
  const [copied, setCopied] = useState(false);

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(msg.content);
      setCopied(true);
      setTimeout(() => setCopied(false), 2000);
    } catch {
      // fallback
    }
  };

  return (
    <div className={`flex gap-3 animate-slide-up ${isUser ? 'flex-row-reverse' : ''}`}>
      <div
        className={`w-9 h-9 rounded-xl flex items-center justify-center flex-shrink-0 ${
          isUser
            ? 'bg-gradient-to-br from-cyan-500 to-cyan-700'
            : 'bg-gradient-to-br from-primary-500 to-purple-600'
        }`}
      >
        {isUser ? (
          <UserOutlined className="text-white text-sm" />
        ) : (
          <RobotOutlined className="text-white text-sm" />
        )}
      </div>

      <div className={`max-w-[75%] ${isUser ? 'text-right' : ''} ${msg.chartOption ? 'max-w-[92%] w-[92%]' : ''}`}>
        <div className={isUser ? 'chat-bubble-user px-4 py-3' : 'chat-bubble-ai px-4 py-3'}>
          {msg.content ? (
            <div className="markdown-body text-sm">
              {isUser ? (
                <span>{msg.content}</span>
              ) : (
                <ReactMarkdown remarkPlugins={[remarkGfm]} rehypePlugins={[rehypeRaw]}>
                  {msg.content}
                </ReactMarkdown>
              )}
              {!isUser && msg.status === 'streaming' && (
                <span className="inline-block w-1.5 h-4 bg-primary-500 animate-pulse ml-0.5 align-text-bottom rounded-sm" />
              )}
            </div>
          ) : (
            <div className="typing-indicator py-1">
              <span />
              <span />
              <span />
            </div>
          )}
        </div>

        {/* ECharts chart */}
        {!isUser && msg.chartOption && <EChartsRenderer option={msg.chartOption} />}

        {/* Actions */}
        {!isUser && msg.status === 'done' && msg.content && (
          <div className="mt-2 opacity-0 hover:opacity-100 transition-opacity">
            <Button
              type="text"
              size="small"
              onClick={handleCopy}
              className="!text-gray-400 hover:!text-primary-500 !text-xs"
            >
              {copied ? '已复制' : '复制'}
            </Button>
          </div>
        )}
      </div>
    </div>
  );
}
