import { create } from 'zustand';
import type { SalesUserInfo, SalesChatMessage, SalesChatSession } from '@/types/sales';
import { salesAgentApi, salesAuthApi } from '@/api/salesApi';
import { consumeSse } from '@/api/sse';
import { useAuthStore } from '@/store/useAuthStore';

const SESSION_KEY_PREFIX = 'sales-chat-sessions';

/** 根据用户名生成隔离的 localStorage key */
function sessionKey(username?: string): string {
  if (!username) return `${SESSION_KEY_PREFIX}:__anonymous__`;
  return `${SESSION_KEY_PREFIX}:${username}`;
}

/** 当前登录用户对应的 localStorage key */
function currentSessionKey(): string {
  try {
    const raw = localStorage.getItem('sales-user');
    const user: SalesUserInfo | null = raw && raw !== 'undefined' ? JSON.parse(raw) : null;
    return sessionKey(user?.username);
  } catch {
    return sessionKey();
  }
}

function loadSessions(): SalesChatSession[] {
  try {
    return JSON.parse(localStorage.getItem(currentSessionKey()) || '[]');
  } catch {
    return [];
  }
}

function saveSessions(sessions: SalesChatSession[], username?: string) {
  try {
    const key = username ? sessionKey(username) : currentSessionKey();
    const toSave = sessions.map((s) => ({
      id: s.id,
      title: s.title,
      createdAt: s.createdAt,
      messages: s.messages.map((m) => ({
        id: m.id,
        role: m.role,
        content: m.content,
        chartOption: m.chartOption || null,
        status: m.status === 'streaming' ? 'done' : m.status,
      })),
    }));
    localStorage.setItem(key, JSON.stringify(toSave));
  } catch {
    // silently ignore storage errors
  }
}

/** 清除指定用户（或当前用户）的聊天历史 */
function clearChatSessions(username?: string) {
  try {
    localStorage.removeItem(username ? sessionKey(username) : currentSessionKey());
  } catch {
    // ignore
  }
}

/** 清除所有用户的聊天历史（用于全部退出） */
function clearAllChatSessions() {
  try {
    const keysToRemove: string[] = [];
    for (let i = 0; i < localStorage.length; i++) {
      const key = localStorage.key(i);
      if (key && key.startsWith(SESSION_KEY_PREFIX)) {
        keysToRemove.push(key);
      }
    }
    keysToRemove.forEach((key) => localStorage.removeItem(key));
  } catch {
    // ignore
  }
}

interface SalesChatState {
  sessions: SalesChatSession[];
  activeSessionId: string | null;
  isStreaming: boolean;
  salesUser: SalesUserInfo | null;
  saToken: string | null;

  setActiveSessionId: (id: string | null) => void;
  setSalesAuth: (user: SalesUserInfo, token: string) => void;
  clearSalesAuth: () => void;
  /** 完整登出：调用后端 /auth/logout（best-effort） + 清理本地状态 + 清除聊天历史。 */
  logout: () => Promise<void>;
  /** 清除聊天历史数据（内存 + localStorage），用于账户切换场景。 */
  clearChatData: () => void;
  createSession: () => SalesChatSession;
  deleteSession: (sessionId: string) => void;
  switchSession: (sessionId: string) => void;
  sendMessage: (text: string) => Promise<void>;
  stopStreaming: () => void;
  patchLastAssistant: (
    sessionId: string,
    patch: Partial<Pick<SalesChatMessage, 'content' | 'chartOption' | 'status'>>,
  ) => void;
}

let abortController: AbortController | null = null;

export const useSalesChatStore = create<SalesChatState>((set, get) => ({
  sessions: loadSessions(),
  activeSessionId: loadSessions()[0]?.id || null,
  isStreaming: false,
  salesUser: (() => {
    try {
      const raw = localStorage.getItem('sales-user');
      return raw && raw !== 'undefined' ? JSON.parse(raw) : null;
    } catch {
      return null;
    }
  })(),
  saToken: localStorage.getItem('token') || null,

  setActiveSessionId: (id) => set({ activeSessionId: id }),

  setSalesAuth: (user, token) => {
    // 先清除旧用户的聊天数据（内存），但保留 localStorage（按用户隔离）
    const prevUser = get().salesUser;
    if (prevUser && prevUser.username !== user.username) {
      // 用户切换：清除内存中的旧聊天数据
      set({ sessions: [], activeSessionId: null });
    }
    localStorage.setItem('sales-user', JSON.stringify(user));
    localStorage.setItem('token', token);
    localStorage.removeItem('sa-token');
    // 统一鉴权：同步到全局 auth store，路由守卫共用同一个 token
    useAuthStore.getState().setAuth({
      userId: user.userId ?? 0,
      username: user.username,
      displayName: user.displayName ?? user.username,
      role: user.role,
      departmentId: null,
      regionId: user.regionId ?? null,
      repId: user.repId ?? null,
    } as any, token);
    // 加载新用户的聊天历史
    const newSessions = loadSessions();
    set({
      salesUser: user,
      saToken: token,
      sessions: newSessions,
      activeSessionId: newSessions[0]?.id || null,
    });
  },

  clearSalesAuth: () => {
    // 清除当前用户的聊天数据（内存 + localStorage）
    const username = get().salesUser?.username;
    clearChatSessions(username);
    localStorage.removeItem('sales-user');
    localStorage.removeItem('sa-token');
    useAuthStore.getState().logout();
    set({ salesUser: null, saToken: null, sessions: [], activeSessionId: null });
  },

  logout: async () => {
    // 后端登出（best-effort：失败也不影响本地清理）
    try {
      await salesAuthApi.logout();
    } catch {
      // ignore — 本地清理是必须的
    }
    // 清除当前用户的聊天数据（内存 + localStorage）
    const username = get().salesUser?.username;
    clearChatSessions(username);
    localStorage.removeItem('sales-user');
    localStorage.removeItem('sa-token');
    useAuthStore.getState().logout();
    set({ salesUser: null, saToken: null, sessions: [], activeSessionId: null });
  },

  clearChatData: () => {
    const username = get().salesUser?.username;
    clearChatSessions(username);
    set({ sessions: [], activeSessionId: null });
  },

  createSession: () => {
    const id = `session-${Date.now()}`;
    const session: SalesChatSession = {
      id,
      title: '新对话',
      createdAt: new Date().toISOString(),
      messages: [],
    };
    set((s) => ({
      sessions: [session, ...s.sessions],
      activeSessionId: id,
    }));
    saveSessions(get().sessions);
    return session;
  },

  deleteSession: (sessionId) => {
    salesAgentApi.clearSession(sessionId).catch(() => {});
    set((s) => {
      const sessions = s.sessions.filter((ss) => ss.id !== sessionId);
      const activeSessionId =
        s.activeSessionId === sessionId
          ? sessions[0]?.id || null
          : s.activeSessionId;
      return { sessions, activeSessionId };
    });
    saveSessions(get().sessions);
  },

  switchSession: (sessionId) => set({ activeSessionId: sessionId }),

  patchLastAssistant: (sessionId, patch) => {
    set((s) => {
      const sessions = s.sessions.map((ss) => {
        if (ss.id !== sessionId) return ss;
        const msgs = [...ss.messages];
        for (let i = msgs.length - 1; i >= 0; i--) {
          if (msgs[i].role === 'assistant') {
            msgs[i] = { ...msgs[i], ...patch };
            break;
          }
        }
        return { ...ss, messages: msgs };
      });
      return { sessions };
    });
  },

  sendMessage: async (text) => {
    const trimmed = text.trim();
    if (!trimmed || get().isStreaming) return;

    let session = get().sessions.find((s) => s.id === get().activeSessionId);
    if (!session) {
      session = get().createSession();
    }
    const sessionId = session.id;
    const isFirstMsg = session.messages.length === 0;

    const userMsg: SalesChatMessage = {
      id: Date.now(),
      role: 'user',
      content: trimmed,
      chartOption: null,
      status: 'done',
    };

    const assistantMsg: SalesChatMessage = {
      id: Date.now() + 1,
      role: 'assistant',
      content: '',
      chartOption: null,
      status: 'streaming',
    };

    set((s) => {
      const sessions = s.sessions.map((ss) => {
        if (ss.id !== sessionId) return ss;
        return {
          ...ss,
          title: isFirstMsg ? trimmed.slice(0, 20) : ss.title,
          messages: [...ss.messages, userMsg, assistantMsg],
        };
      });
      return { sessions, isStreaming: true };
    });

    abortController = new AbortController();

    let fullContent = '';
    let chartResolved = false;
    let chartMarkerIdx = -1;
    const CHART_MARKER = 'CHART_JSON:';

    try {
      const activeSession = get().sessions.find((s) => s.id === sessionId);
      const response = await salesAgentApi.chatStream(activeSession?.conversationId, trimmed);

      if (response.status === 401) {
        get().clearSalesAuth();
        window.location.href = '/login';
        return;
      }
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      if (!response.body) throw new Error('No response body');

      await consumeSse(response, ({ event, data }) => {
        if (event === 'meta') {
          try {
            const parsed = JSON.parse(data);
            if (parsed.conversationId) {
              set((s) => ({
                sessions: s.sessions.map((ss) =>
                  ss.id === sessionId ? { ...ss, conversationId: parsed.conversationId } : ss),
              }));
            }
          } catch {}
          return;
        }
        if (event === 'done' || event === 'status' || event === 'sources') return;
        if (event === 'error') {
          let errorMessage = '生成失败，请稍后重试。';
          try {
            const parsed = JSON.parse(data);
            if (parsed.message) errorMessage = parsed.message;
          } catch {}
          get().patchLastAssistant(sessionId, { content: errorMessage, status: 'error' });
          return;
        }
        if (event === 'chart') {
          try {
            const parsed = JSON.parse(data);
            if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
              chartResolved = true;
              get().patchLastAssistant(sessionId, { chartOption: parsed });
            }
          } catch {}
          return;
        }

        const token = data;
        if (token.trimEnd() === '[DONE]') return;

        fullContent += token;

        if (chartResolved) return;

        if (chartMarkerIdx === -1) {
          chartMarkerIdx = fullContent.indexOf(CHART_MARKER);
        }

        if (chartMarkerIdx !== -1) {
          const jsonStr = fullContent.slice(chartMarkerIdx + CHART_MARKER.length).trim();
          try {
            const parsed = JSON.parse(jsonStr);
            // 防御性校验：parsed 必须是非空对象，防止 ECharts 'in' 操作符报错
            if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
              chartResolved = true;
              const textPart = fullContent.slice(0, chartMarkerIdx).trim() || '已为您生成图表，请查看下方：';
              get().patchLastAssistant(sessionId, { content: textPart, chartOption: parsed });
            }
          } catch {
            const textPart = fullContent.slice(0, chartMarkerIdx).trim() || '正在生成图表数据...';
            get().patchLastAssistant(sessionId, { content: textPart });
          }
        } else {
          get().patchLastAssistant(sessionId, { content: fullContent });
        }
      });

      if (!chartResolved && chartMarkerIdx !== -1) {
        const jsonStr = fullContent.slice(chartMarkerIdx + CHART_MARKER.length).trim();
        try {
          const parsed = JSON.parse(jsonStr);
          if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
            const textPart = fullContent.slice(0, chartMarkerIdx).trim() || '已为您生成图表，请查看下方：';
            get().patchLastAssistant(sessionId, { content: textPart, chartOption: parsed });
          } else {
            get().patchLastAssistant(sessionId, { content: fullContent.slice(0, chartMarkerIdx).trim() });
          }
        } catch {
          get().patchLastAssistant(sessionId, { content: fullContent.slice(0, chartMarkerIdx).trim() });
        }
      }

      get().patchLastAssistant(sessionId, { status: 'done' });
    } catch (err: any) {
      if (err.name === 'AbortError') {
        get().patchLastAssistant(sessionId, { status: 'done' });
      } else {
        get().patchLastAssistant(sessionId, {
          content: '请求失败，请检查后端服务是否正常运行。',
          status: 'error',
        });
      }
    } finally {
      set({ isStreaming: false });
      abortController = null;
      saveSessions(get().sessions);
    }
  },

  stopStreaming: () => {
    abortController?.abort();
  },
}));
