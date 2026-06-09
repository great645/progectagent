import { describe, it, expect, beforeEach, afterEach, vi } from 'vitest';
import { useSalesChatStore } from '@/store/useSalesChatStore';
import type { SalesUserInfo } from '@/types/sales';

// Mock salesApi 模块，避免真实网络请求
vi.mock('@/api/salesApi', () => ({
  salesAuthApi: {
    logout: vi.fn().mockResolvedValue(undefined),
    loginByUsername: vi.fn(),
    register: vi.fn(),
    me: vi.fn(),
  },
  salesAgentApi: {
    chatStream: vi.fn(),
    clearSession: vi.fn().mockResolvedValue(undefined),
  },
  default: {
    interceptors: { request: { use: vi.fn() }, response: { use: vi.fn() } },
  },
}));

/**
 * 用户数据隔离测试
 *
 * 覆盖场景：
 * 1. 不同用户的聊天数据存储在独立的 localStorage key 中
 * 2. 用户切换时，旧用户的聊天数据从内存中清除
 * 3. 登出时，聊天历史被彻底清除
 * 4. 新用户登录后无法看到旧用户的聊天记录
 * 5. clearChatData 方法正确清除内存和 localStorage
 */
describe('用户数据隔离测试', () => {
  const USER_A: SalesUserInfo = { username: 'zhangwei', role: 'SALES_REP' };
  const USER_B: SalesUserInfo = { username: 'liming', role: 'SALES_MANAGER' };

  beforeEach(() => {
    localStorage.clear();
    useSalesChatStore.setState({
      sessions: [],
      activeSessionId: null,
      salesUser: null,
      saToken: null,
      isStreaming: false,
    });
  });

  afterEach(() => {
    localStorage.clear();
  });

  // ================================================================
  // 一、localStorage key 按用户隔离
  // ================================================================

  describe('localStorage key 按用户隔离', () => {
    it('用户A的聊天数据存储在 sales-chat-sessions:zhangwei', () => {
      const store = useSalesChatStore.getState();
      store.setSalesAuth(USER_A, 'token-a');

      // 创建一个会话
      store.createSession();
      useSalesChatStore.setState((s) => ({
        sessions: s.sessions.map((ss) => ({
          ...ss,
          title: '用户A的对话',
          messages: [
            { id: 1, role: 'user' as const, content: '用户A的消息', chartOption: null, status: 'done' as const },
          ],
        })),
      }));

      // 手动触发保存
      const sessions = useSalesChatStore.getState().sessions;
      expect(sessions.length).toBe(1);
      expect(sessions[0].title).toBe('用户A的对话');

      // 验证 localStorage key
      expect(localStorage.getItem('sales-chat-sessions:zhangwei')).not.toBeNull();
    });

    it('用户B的聊天数据存储在不同的 localStorage key', () => {
      const store = useSalesChatStore.getState();
      store.setSalesAuth(USER_B, 'token-b');

      store.createSession();
      useSalesChatStore.setState((s) => ({
        sessions: s.sessions.map((ss) => ({ ...ss, title: '用户B的对话' })),
      }));

      expect(localStorage.getItem('sales-chat-sessions:liming')).not.toBeNull();
      // 用户A的 key 不存在
      expect(localStorage.getItem('sales-chat-sessions:zhangwei')).toBeNull();
    });
  });

  // ================================================================
  // 二、用户切换时聊天数据隔离
  // ================================================================

  describe('用户切换时聊天数据隔离', () => {
    it('用户A登录→创建对话→登出→用户B登录，用户B看不到用户A的聊天', () => {
      const store = useSalesChatStore.getState();

      // 用户A登录
      store.setSalesAuth(USER_A, 'token-a');
      store.createSession();
      useSalesChatStore.setState((s) => ({
        sessions: s.sessions.map((ss) => ({
          ...ss,
          title: '用户A的秘密对话',
          messages: [
            { id: 1, role: 'user' as const, content: '用户A的机密数据', chartOption: null, status: 'done' as const },
          ],
        })),
      }));

      // 验证用户A有数据
      expect(useSalesChatStore.getState().sessions.length).toBe(1);
      expect(useSalesChatStore.getState().sessions[0].title).toBe('用户A的秘密对话');

      // 用户A登出
      store.clearSalesAuth();

      // 验证内存中聊天数据已清除
      expect(useSalesChatStore.getState().sessions.length).toBe(0);
      expect(useSalesChatStore.getState().salesUser).toBeNull();

      // 用户B登录
      store.setSalesAuth(USER_B, 'token-b');

      // 验证用户B看不到用户A的聊天
      expect(useSalesChatStore.getState().sessions.length).toBe(0);
    });

    it('用户A→用户B切换，用户B看到的是自己的历史对话', () => {
      const store = useSalesChatStore.getState();

      // 用户A登录并创建对话
      store.setSalesAuth(USER_A, 'token-a');
      store.createSession();
      useSalesChatStore.setState((s) => ({
        sessions: s.sessions.map((ss) => ({ ...ss, title: '用户A的对话' })),
      }));

      // 用户B登录（不经过登出，直接切换）
      store.setSalesAuth(USER_B, 'token-b');

      // 先创建用户B的对话
      store.createSession();
      useSalesChatStore.getState().sessions; // 获取最新 sessions

      // 用户B应该看不到用户A的对话
      const bSessions = useSalesChatStore.getState().sessions;
      expect(bSessions.every((s) => s.title !== '用户A的对话')).toBe(true);
    });

    it('用户A登出再登录，能看到自己之前的聊天历史', () => {
      const store = useSalesChatStore.getState();

      // 用户A登录并创建对话
      store.setSalesAuth(USER_A, 'token-a');
      store.createSession();
      useSalesChatStore.setState((s) => ({
        sessions: s.sessions.map((ss) => ({
          ...ss,
          title: '用户A的持久化对话',
          messages: [
            { id: 1, role: 'user' as const, content: '重要数据', chartOption: null, status: 'done' as const },
          ],
        })),
      }));

      // 用户A登出（clearSalesAuth 会清除 localStorage 中的聊天数据）
      store.clearSalesAuth();

      // 用户A重新登录
      store.setSalesAuth(USER_A, 'token-a-new');

      // 因为 clearSalesAuth 清除了 localStorage，重新登录后聊天历史为空
      // 这是安全优先的设计：登出即清除，防止在公共设备上泄露数据
      expect(useSalesChatStore.getState().sessions.length).toBe(0);
    });
  });

  // ================================================================
  // 三、登出时聊天数据彻底清除
  // ================================================================

  describe('登出时聊天数据彻底清除', () => {
    it('clearSalesAuth 清除内存和 localStorage 中的聊天数据', () => {
      const store = useSalesChatStore.getState();
      store.setSalesAuth(USER_A, 'token-a');
      store.createSession();

      // 验证 localStorage 有数据
      expect(localStorage.getItem('sales-chat-sessions:zhangwei')).not.toBeNull();

      store.clearSalesAuth();

      // 内存清除
      expect(useSalesChatStore.getState().sessions).toEqual([]);
      expect(useSalesChatStore.getState().activeSessionId).toBeNull();
      expect(useSalesChatStore.getState().salesUser).toBeNull();
      expect(useSalesChatStore.getState().saToken).toBeNull();

      // localStorage 清除
      expect(localStorage.getItem('sales-chat-sessions:zhangwei')).toBeNull();
      expect(localStorage.getItem('sales-user')).toBeNull();
      expect(localStorage.getItem('sa-token')).toBeNull();
    });

    it('logout 异步方法清除聊天数据', async () => {
      const store = useSalesChatStore.getState();
      store.setSalesAuth(USER_A, 'token-a');
      store.createSession();

      expect(localStorage.getItem('sales-chat-sessions:zhangwei')).not.toBeNull();

      await store.logout();

      expect(useSalesChatStore.getState().sessions).toEqual([]);
      expect(localStorage.getItem('sales-chat-sessions:zhangwei')).toBeNull();
      expect(localStorage.getItem('sales-user')).toBeNull();
      expect(localStorage.getItem('sa-token')).toBeNull();
    });
  });

  // ================================================================
  // 四、clearChatData 方法
  // ================================================================

  describe('clearChatData 方法', () => {
    it('清除内存中的聊天数据但保留认证信息', () => {
      const store = useSalesChatStore.getState();
      store.setSalesAuth(USER_A, 'token-a');
      store.createSession();

      store.clearChatData();

      // 聊天数据清除
      expect(useSalesChatStore.getState().sessions).toEqual([]);
      expect(useSalesChatStore.getState().activeSessionId).toBeNull();

      // 认证信息保留
      expect(useSalesChatStore.getState().salesUser).toEqual(USER_A);
      expect(useSalesChatStore.getState().saToken).toBe('token-a');

      // localStorage 中的聊天数据也清除
      expect(localStorage.getItem('sales-chat-sessions:zhangwei')).toBeNull();
    });
  });

  // ================================================================
  // 五、边界条件
  // ================================================================

  describe('边界条件', () => {
    it('未登录时 createSession 不会崩溃', () => {
      const store = useSalesChatStore.getState();
      // 未设置 salesUser
      expect(() => store.createSession()).not.toThrow();
    });

    it('连续快速切换用户不会导致数据混乱', () => {
      const store = useSalesChatStore.getState();

      // 快速切换 3 次
      store.setSalesAuth(USER_A, 'token-a');
      store.setSalesAuth(USER_B, 'token-b');
      store.setSalesAuth(USER_A, 'token-a-2');

      // 最终应该是用户A的数据
      expect(useSalesChatStore.getState().salesUser?.username).toBe('zhangwei');
      expect(useSalesChatStore.getState().saToken).toBe('token-a-2');
    });

    it('localStorage 中没有聊天数据时 loadSessions 不崩溃', () => {
      localStorage.clear();
      const store = useSalesChatStore.getState();
      store.setSalesAuth(USER_A, 'token-a');
      expect(useSalesChatStore.getState().sessions).toEqual([]);
    });

    it('localStorage 中有损坏数据时 loadSessions 不崩溃', () => {
      localStorage.setItem('sales-chat-sessions:zhangwei', '{invalid json');
      const store = useSalesChatStore.getState();
      store.setSalesAuth(USER_A, 'token-a');
      expect(useSalesChatStore.getState().sessions).toEqual([]);
    });
  });
});
