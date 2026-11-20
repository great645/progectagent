import { useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { Form, Input, Button, App, Tabs, Tag, Alert, Select } from 'antd';
import {
  UserOutlined,
  LockOutlined,
  ThunderboltOutlined,
  LineChartOutlined,
} from '@ant-design/icons';
import { authApi } from '@/api';
import { salesAuthApi } from '@/api/salesApi';
import { useAuthStore } from '@/store/useAuthStore';
import { useSalesChatStore } from '@/store/useSalesChatStore';
import type { RagRegisterRequest } from '@/types';

function RagLoginForm({ onSwitchToRegister }: { onSwitchToRegister: () => void }) {
  const [loading, setLoading] = useState(false);
  const navigate = useNavigate();
  const { message } = App.useApp();
  const setAuth = useAuthStore((s) => s.setAuth);

  // 从 axios 错误对象中安全提取后端返回的错误信息
  const extractError = (err: any, fallback: string) => {
    const data = err?.response?.data;
    if (typeof data === 'string' && data) return data;
    if (data?.message) return data.message;
    if (err?.message) return err.message;
    return fallback;
  };

  const onFinish = async (values: { username: string; password: string }) => {
    // 防止输入首尾空白导致"看似填了但实际为空"的体验问题
    const username = (values.username || '').trim();
    const password = values.password || '';
    if (!username || !password) {
      message.warning('请输入用户名和密码');
      return;
    }

    setLoading(true);
    try {
      const res = await authApi.login({ username, password });
      const payload: any = res?.data?.data;
      // 兼容：data 可能是 string（旧版 token），也可能是对象
      const token = typeof payload === 'string' ? payload : payload?.token;
      const userId =
        typeof payload === 'string' ? 0 : Number(payload?.userId ?? 0);
      const usernameResp =
        typeof payload === 'string' ? username : payload?.username || username;
      const departmentId =
        typeof payload === 'string' ? '' : payload?.departmentId || '';
      const role =
        typeof payload === 'string' ? 'MEMBER' : payload?.role || 'MEMBER';

      if (!token) {
        message.error('登录响应缺少 token，请联系管理员');
        return;
      }

      setAuth({ userId, username: usernameResp, departmentId, role, token }, token);
      message.success('登录成功');
      navigate('/chat');
    } catch (err: any) {
      // 401 由 axios 拦截器统一处理（清 token + 跳登录），这里只提示非 401
      const status = err?.response?.status;
      if (status !== 401) {
        message.error(extractError(err, '登录失败'));
      }
    } finally {
      setLoading(false);
    }
  };

  return (
    <Form name="rag-login" onFinish={onFinish} size="large" autoComplete="off">
      <Form.Item
        name="username"
        rules={[
          { required: true, message: '请输入用户名' },
          { max: 20, message: '用户名最多 20 个字符' },
        ]}
      >
        <Input
          prefix={<UserOutlined className="text-gray-400" />}
          placeholder="用户名"
          maxLength={20}
        />
      </Form.Item>

      <Form.Item
        name="password"
        rules={[
          { required: true, message: '请输入密码' },
          { max: 32, message: '密码最多 32 个字符' },
        ]}
      >
        <Input.Password
          prefix={<LockOutlined className="text-gray-400" />}
          placeholder="密码"
          maxLength={32}
        />
      </Form.Item>

      <Form.Item className="mb-4">
        <Button
          type="primary"
          htmlType="submit"
          loading={loading}
          block
          className="h-12 text-base font-medium !bg-gradient-to-r !from-primary-600 !to-primary-500 hover:!from-primary-500 hover:!to-primary-400 !border-none shadow-lg shadow-primary-300/30"
        >
          登 录
        </Button>
      </Form.Item>

      <div className="text-center text-xs text-gray-500 space-y-1">
        <p>
          演示账号：<span className="text-primary-600 font-medium">admin</span> / <span className="text-primary-600 font-medium">demo123</span>
        </p>
        <p>
          <span className="text-primary-600 font-medium">hr001</span> / <span className="text-primary-600 font-medium">tech001</span> (部门用户)
        </p>
        <p className="pt-2">
          还没有账号？
          <a onClick={onSwitchToRegister} className="text-primary-600 cursor-pointer hover:underline">立即注册</a>
        </p>
      </div>
    </Form>
  );
}

function RagRegisterForm({ onSwitchToLogin }: { onSwitchToLogin: () => void }) {
  const [loading, setLoading] = useState(false);
  const navigate = useNavigate();
  const { message } = App.useApp();
  const setAuth = useAuthStore((s) => s.setAuth);
  const [form] = Form.useForm();

  const extractError = (err: any, fallback: string) => {
    const data = err?.response?.data;
    if (typeof data === 'string' && data) return data;
    if (data?.message) return data.message;
    if (err?.message) return err.message;
    return fallback;
  };

  const onFinish = async (values: RagRegisterRequest) => {
    // trim 后若 username 为空，直接拦截
    const username = (values.username || '').trim();
    if (!username) {
      message.warning('请输入有效的用户名');
      return;
    }
    const payload = { ...values, username };

    setLoading(true);
    try {
      const res = await authApi.register(payload);
      const data: any = res?.data?.data;
      if (!data?.token) {
        message.error('注册响应缺少 token，请联系管理员');
        return;
      }
      setAuth(
        {
          userId: data.userId,
          username: data.username,
          departmentId: data.departmentId,
          role: data.role,
          token: data.token,
        },
        data.token,
      );
      message.success('注册成功，已自动登录');
      navigate('/chat');
    } catch (err: any) {
      const status = err?.response?.status;
      if (status === 409) {
        message.error('该用户名已被使用');
      } else if (status === 429) {
        message.error('注册过于频繁，请稍后再试');
      } else if (status !== 401) {
        message.error(extractError(err, '注册失败'));
      }
    } finally {
      setLoading(false);
    }
  };

  return (
    <Form
      form={form}
      name="rag-register"
      onFinish={onFinish}
      size="large"
      autoComplete="off"
    >
      <Form.Item
        name="username"
        rules={[
          { required: true, message: '请输入用户名' },
          { pattern: /^[a-zA-Z][a-zA-Z0-9_]{3,19}$/, message: '以字母开头，4-20位字母/数字/下划线' },
          { max: 20, message: '用户名最多 20 个字符' },
        ]}
        getValueFromEvent={(e) => (e.target.value || '').trim()}
      >
        <Input
          prefix={<UserOutlined />}
          placeholder="用户名（字母开头，4-20位）"
          maxLength={20}
        />
      </Form.Item>

      <Form.Item
        name="password"
        rules={[
          { required: true, message: '请输入密码' },
          { pattern: /^(?=.*[A-Za-z])(?=.*\d)[A-Za-z\d@$!%*#?&._-]{8,32}$/, message: '8-32位，必须包含字母和数字' },
        ]}
      >
        <Input.Password
          prefix={<LockOutlined />}
          placeholder="密码"
          maxLength={32}
        />
      </Form.Item>

      <Form.Item
        name="confirmPassword"
        dependencies={['password']}
        rules={[
          { required: true, message: '请再次输入密码' },
          ({ getFieldValue }) => ({
            validator(_, value) {
              if (!value || getFieldValue('password') === value) {
                return Promise.resolve();
              }
              return Promise.reject(new Error('两次输入的密码不一致'));
            },
          }),
        ]}
      >
        <Input.Password
          prefix={<LockOutlined />}
          placeholder="确认密码"
          maxLength={32}
        />
      </Form.Item>

      <Form.Item
        name="departmentId"
        rules={[{ required: true, message: '请选择所属部门' }]}
      >
        <Select
          size="large"
          placeholder="请选择所属部门"
          options={[
            { value: 'HR', label: 'HR（人力资源）' },
            { value: 'TECH', label: 'TECH（技术）' },
            { value: 'ALL', label: 'ALL（全体可见）' },
          ]}
        />
      </Form.Item>

      <Form.Item className="mb-4">
        <Button
          type="primary"
          htmlType="submit"
          loading={loading}
          block
          className="h-12 text-base font-medium !bg-gradient-to-r !from-primary-600 !to-primary-500 hover:!from-primary-500 hover:!to-primary-400 !border-none shadow-lg shadow-primary-300/30"
        >
          注 册
        </Button>
      </Form.Item>

      <div className="text-center text-xs text-gray-500">
        已有账号？
        <a onClick={onSwitchToLogin} className="text-primary-600 cursor-pointer hover:underline ml-1">返回登录</a>
      </div>
    </Form>
  );
}

function RagPanel() {
  const [mode, setMode] = useState<'login' | 'register'>('login');
  return mode === 'login' ? (
    <RagLoginForm onSwitchToRegister={() => setMode('register')} />
  ) : (
    <RagRegisterForm onSwitchToLogin={() => setMode('login')} />
  );
}

function SalesLoginForm({ onSwitchToRegister }: { onSwitchToRegister: () => void }) {
  const [loading, setLoading] = useState(false);
  const [selectedDemo, setSelectedDemo] = useState<string | null>(null);
  const [form] = Form.useForm();
  const navigate = useNavigate();
  const { message } = App.useApp();
  const setSalesAuth = useSalesChatStore((s) => s.setSalesAuth);

  // 错误信息兜底：兼容 string/Map/Error
  const extractError = (err: any, fallback: string) => {
    const data = err?.response?.data;
    if (typeof data === 'string' && data) return data;
    if (data?.message) return data.message;
    if (err?.message) return err.message;
    return fallback;
  };

  const onFinish = async (values: { username: string; password: string }) => {
    const username = (values.username || '').trim();
    const password = values.password || '';
    if (!username || !password) {
      message.warning('请输入账号和密码');
      return;
    }

    setLoading(true);
    try {
      const res = await salesAuthApi.loginByUsername({ username, password });
      const data: any = res?.data?.data;
      if (!data?.token) {
        message.error('登录响应缺少 token');
        return;
      }
      setSalesAuth(
        {
          userId: data.userId,
          username: data.username,
          displayName: data.displayName,
          role: data.role,
          regionId: data.regionId ?? null,
          repId: data.repId ?? null,
        },
        data.token,
      );
      // setSalesAuth 内部已处理用户切换时的聊天数据隔离
      message.success('登录成功');
      navigate('/sales');
    } catch (err: any) {
      const status = err?.response?.status;
      if (status === 401) {
        // 401 由 axios 拦截器统一处理（清 token + 跳登录），但仍给个明确提示
        message.error('账号或密码错误');
      } else if (status === 400) {
        message.error('请输入完整的账号和密码');
      } else {
        message.error(extractError(err, '登录失败'));
      }
    } finally {
      setLoading(false);
    }
  };

  // 🔒 P0 修复：演示账号为 username + 统一密码 demo123
  // 启动时 DemoAccountInitializer 会为 sa_sales_rep 中 username 为空的记录
  // 自动补齐 username（取 email 本地名）和 password_hash（BCrypt("demo123")）
  const demoAccounts = [
    { label: '大区经理 - 李明',  username: 'liming',   password: 'demo123' },
    { label: '销售代表 - 张伟',  username: 'zhangwei', password: 'demo123' },
    { label: '销售总监 - 黄总',  username: 'huang',    password: 'demo123' },
  ];

  const handleQuickSelect = (username: string, password: string) => {
    setSelectedDemo(username);
    form.setFieldsValue({ username, password });
  };

  return (
    <Form
      form={form}
      name="sales-login"
      onFinish={onFinish}
      size="large"
      autoComplete="off"
    >
      <Form.Item
        name="username"
        rules={[
          { required: true, message: '请输入账号' },
          { pattern: /^[a-zA-Z][a-zA-Z0-9_]{3,19}$/, message: '账号格式：字母开头，4-20位字母/数字/下划线' },
          { max: 20, message: '账号最多 20 个字符' },
        ]}
        getValueFromEvent={(e) => (e.target.value || '').trim()}
      >
        <Input
          prefix={<UserOutlined className="text-gray-400" />}
          placeholder="账号（用户名）"
          maxLength={20}
        />
      </Form.Item>

      <Form.Item
        name="password"
        rules={[
          { required: true, message: '请输入密码' },
          { min: 6, message: '密码至少 6 位' },
          { max: 32, message: '密码最多 32 位' },
        ]}
      >
        <Input.Password
          prefix={<LockOutlined className="text-gray-400" />}
          placeholder="密码"
          maxLength={32}
        />
      </Form.Item>

      <Form.Item className="mb-4">
        <Button
          type="primary"
          htmlType="submit"
          loading={loading}
          block
          className="h-12 text-base font-medium !bg-gradient-to-r !from-cyan-600 !to-cyan-500 hover:!from-cyan-500 hover:!to-cyan-400 !border-none shadow-lg shadow-cyan-300/30"
        >
          登 录
        </Button>
      </Form.Item>

      <div className="text-center text-xs text-gray-500">
        <p className="mb-2">快速体验账号（点击自动填入，密码统一为 <span className="text-cyan-700 font-medium">demo123</span>）</p>
        <div className="flex flex-wrap gap-2 justify-center mb-3">
          {demoAccounts.map((demo) => (
            <Tag
              key={demo.username}
              className={`cursor-pointer transition-all ${
                selectedDemo === demo.username
                  ? '!bg-cyan-100 !border-cyan-400 !text-cyan-800 !font-semibold'
                  : '!bg-cyan-50 !border-cyan-200 !text-cyan-700 hover:!bg-cyan-100'
              }`}
              onClick={() => handleQuickSelect(demo.username, demo.password)}
            >
              {demo.label}
            </Tag>
          ))}
        </div>
        <p className="pt-1">
          还没有账号？
          <a onClick={onSwitchToRegister} className="text-cyan-600 cursor-pointer hover:underline">立即注册</a>
        </p>
      </div>
    </Form>
  );
}

function SalesRegisterForm({ onSwitchToLogin }: { onSwitchToLogin: () => void }) {
  const [loading, setLoading] = useState(false);
  const navigate = useNavigate();
  const { message, modal } = App.useApp();
  const setSalesAuth = useSalesChatStore((s) => s.setSalesAuth);
  const [form] = Form.useForm();

  const extractError = (err: any, fallback: string) => {
    const data = err?.response?.data;
    if (typeof data === 'string' && data) return data;
    if (data?.message) return data.message;
    if (err?.message) return err.message;
    return fallback;
  };

  const onFinish = async (values: any) => {
    // trim username，避免前后空白导致与已有用户冲突
    const username = (values.username || '').trim();
    if (!username) {
      message.warning('请输入有效的用户名');
      return;
    }
    const payload = { ...values, username };

    setLoading(true);
    try {
      const res = await salesAuthApi.register(payload);
      const data: any = res?.data;
      if (!data?.token) {
        message.error('注册响应缺少 token');
        return;
      }
      setSalesAuth({ username: data.username, role: data.role }, data.token);
      // setSalesAuth 内部已处理用户切换时的聊天数据隔离

      // 后端若检测到用户申请了 MANAGER/DIRECTOR，会下发 warning + 自动降级为 REP
      if (data.warning) {
        modal.info({
          title: '注册成功（角色已降级）',
          content: data.warning,
          okText: '我知道了',
        });
      }
      message.success('注册成功，已自动登录');
      navigate('/sales');
    } catch (err: any) {
      const status = err?.response?.status;
      if (status === 409) {
        message.error('该用户名已被使用');
      } else if (status === 429) {
        message.error('注册过于频繁，请稍后再试');
      } else if (status !== 401) {
        message.error(extractError(err, '注册失败'));
      }
    } finally {
      setLoading(false);
    }
  };

  return (
    <Form
      form={form}
      name="sales-register"
      onFinish={onFinish}
      size="large"
      autoComplete="off"
    >
      <Form.Item
        name="username"
        rules={[
          { required: true, message: '请输入用户名' },
          { pattern: /^[a-zA-Z][a-zA-Z0-9_]{3,19}$/, message: '以字母开头，4-20位字母/数字/下划线' },
          { max: 20, message: '用户名最多 20 个字符' },
        ]}
        getValueFromEvent={(e) => (e.target.value || '').trim()}
      >
        <Input
          prefix={<UserOutlined />}
          placeholder="用户名"
          maxLength={20}
        />
      </Form.Item>

      <Form.Item
        name="name"
        rules={[
          { required: true, message: '请输入真实姓名' },
          { pattern: /^[\u4e00-\u9fa5a-zA-Z·\s]{2,20}$/, message: '2-20位中文/英文' },
        ]}
        getValueFromEvent={(e) => (e.target.value || '').trim()}
      >
        <Input
          prefix={<UserOutlined />}
          placeholder="真实姓名"
          maxLength={20}
        />
      </Form.Item>

      <Form.Item
        name="password"
        rules={[
          { required: true, message: '请输入密码' },
          { pattern: /^(?=.*[A-Za-z])(?=.*\d)[A-Za-z\d@$!%*#?&._-]{8,32}$/, message: '8-32位，必须包含字母和数字' },
        ]}
      >
        <Input.Password
          prefix={<LockOutlined />}
          placeholder="密码"
          maxLength={32}
        />
      </Form.Item>

      <Form.Item
        name="confirmPassword"
        dependencies={['password']}
        rules={[
          { required: true, message: '请再次输入密码' },
          ({ getFieldValue }) => ({
            validator(_, value) {
              if (!value || getFieldValue('password') === value) {
                return Promise.resolve();
              }
              return Promise.reject(new Error('两次输入的密码不一致'));
            },
          }),
        ]}
      >
        <Input.Password
          prefix={<LockOutlined />}
          placeholder="确认密码"
          maxLength={32}
        />
      </Form.Item>

      <Form.Item
        name="regionId"
        rules={[
          { required: true, message: '请选择所属大区' },
          {
            validator(_, value) {
              if (value === undefined || value === null) {
                return Promise.resolve();
              }
              const n = Number(value);
              if (!Number.isInteger(n) || n <= 0) {
                return Promise.reject(new Error('请选择有效的大区'));
              }
              return Promise.resolve();
            },
          },
        ]}
      >
        <Select
          size="large"
          placeholder="请选择所属大区"
          options={[
            { value: 1, label: '1 - 华东区' },
            { value: 2, label: '2 - 华南区' },
            { value: 3, label: '3 - 华北区' },
            { value: 4, label: '4 - 华中区' },
            { value: 5, label: '5 - 西南区' },
          ]}
        />
      </Form.Item>

      <Form.Item
        name="role"
        rules={[{ required: true, message: '请选择角色' }]}
        initialValue="SALES_REP"
      >
        <Select
          size="large"
          placeholder="请选择角色"
          disabled
          options={[
            // 🔒 P0 修复：前端屏蔽 SALES_MANAGER / SALES_DIRECTOR 自选
            // 实际演示中角色由后端统一授信，注册只能为 SALES_REP
            { value: 'SALES_REP', label: '销售代表（看本人数据）' },
          ]}
        />
      </Form.Item>

      <div className="text-xs text-gray-500 -mt-3 mb-3">
        * 主管 / 总监角色需管理员审核开通，请先以销售代表身份注册
      </div>

      <Form.Item className="mb-4">
        <Button
          type="primary"
          htmlType="submit"
          loading={loading}
          block
          className="h-12 text-base font-medium !bg-gradient-to-r !from-cyan-600 !to-cyan-500 hover:!from-cyan-500 hover:!to-cyan-400 !border-none shadow-lg shadow-cyan-300/30"
        >
          注 册
        </Button>
      </Form.Item>

      <div className="text-center text-xs text-gray-500">
        已有账号？
        <a onClick={onSwitchToLogin} className="text-cyan-600 cursor-pointer hover:underline ml-1">返回登录</a>
      </div>
    </Form>
  );
}

function SalesPanel() {
  const [mode, setMode] = useState<'login' | 'register'>('login');
  return mode === 'login' ? (
    <SalesLoginForm onSwitchToRegister={() => setMode('register')} />
  ) : (
    <SalesRegisterForm onSwitchToLogin={() => setMode('login')} />
  );
}

const REASON_MAP: Record<string, { tab: string; message: string }> = {
  'rag-required': {
    tab: 'rag',
    message: '访问知识库模块需要先登录知识库系统',
  },
  'sales-required': {
    tab: 'sales',
    message: '访问销售分析模块需要先登录销售系统',
  },
};

export default function LoginPage() {
  const [searchParams] = useSearchParams();
  const reason = searchParams.get('reason') || '';
  const defaultTab = searchParams.get('tab') || 'rag';

  const reasonInfo = REASON_MAP[reason];

  const tabItems = [
    {
      key: 'rag',
      label: (
        <span className="flex items-center gap-2">
          <ThunderboltOutlined /> 知识库系统
        </span>
      ),
      children: <RagPanel />,
    },
    {
      key: 'sales',
      label: (
        <span className="flex items-center gap-2">
          <LineChartOutlined /> 销售分析
        </span>
      ),
      children: <SalesPanel />,
    },
  ];

  return (
    <div className="min-h-screen flex items-center justify-center bg-hero-pattern relative overflow-hidden">
      <div className="absolute inset-0">
        <div className="absolute top-1/4 left-1/4 w-96 h-96 bg-primary-200/40 rounded-full blur-3xl" />
        <div className="absolute bottom-1/4 right-1/4 w-80 h-80 bg-purple-200/40 rounded-full blur-3xl" />
        <div className="absolute top-1/2 left-1/2 -translate-x-1/2 -translate-y-1/2 w-[600px] h-[600px] bg-primary-100/30 rounded-full blur-3xl" />
      </div>

      <div className="relative z-10 w-full max-w-md px-4 animate-fade-in">
        <div className="bg-white rounded-2xl shadow-xl shadow-primary-100/50 border border-gray-100 p-10">
          <div className="text-center mb-8">
            <div className="inline-flex items-center justify-center w-20 h-20 rounded-2xl bg-gradient-to-br from-primary-500 to-purple-600 mb-6 shadow-lg shadow-primary-300/30">
              <ThunderboltOutlined className="text-4xl text-white" />
            </div>
            <h1 className="text-3xl font-bold gradient-text mb-2">智能助手平台</h1>
            <p className="text-gray-500 text-sm">知识库问答 · 销售数据分析</p>
          </div>

          {reasonInfo && (
            <Alert
              message={reasonInfo.message}
              type="info"
              showIcon
              className="mb-4"
            />
          )}

          <Tabs
            items={tabItems}
            centered
            defaultActiveKey={defaultTab}
            className="[&_.ant-tabs-nav]:mb-6"
          />
        </div>
      </div>
    </div>
  );
}
