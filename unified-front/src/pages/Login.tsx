import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { App, Button, Card, Form, Input, Segmented, Select, Tag, Typography } from 'antd';
import { LockOutlined, UserOutlined } from '@ant-design/icons';
import { authApi } from '@/api';
import { useAuthStore } from '@/store/useAuthStore';
import type { RagRegisterRequest } from '@/types';

type View = 'login' | 'register';

const DEMO_ACCOUNTS = [
  { username: 'manager01', role: '管理层', desc: '管理驾驶舱' },
  { username: 'finance01', role: '财务', desc: '财务中心' },
  { username: 'supply01', role: '供应链', desc: '供应链中心' },
  { username: 'liming', role: '销售经理', desc: '销售中心' },
  { username: 'admin', role: '管理员', desc: '全部模块' },
  { username: 'hr001', role: '知识库成员', desc: '文档问答' },
];

function homeForRole(role?: string): string {
  if (role === 'FINANCE') return '/finance';
  if (role === 'SUPPLY_CHAIN') return '/supply-chain';
  if (role === 'MANAGEMENT' || role === 'ADMIN') return '/management';
  if (role?.startsWith('SALES_')) return '/sales';
  return '/chat';
}

export default function LoginPage() {
  const [view, setView] = useState<View>('login');
  const [loading, setLoading] = useState(false);
  const { message } = App.useApp();
  const navigate = useNavigate();
  const setAuth = useAuthStore((s) => s.setAuth);

  const extractError = (err: any, fallback: string) => {
    const data = err?.response?.data;
    if (typeof data === 'string' && data) return data;
    if (data?.message) return data.message;
    if (err?.message) return err.message;
    return fallback;
  };

  const onLogin = async (values: { username: string; password: string }) => {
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
      const token = typeof payload === 'string' ? payload : payload?.token;
      if (!token) {
        message.error('登录响应缺少 token，请联系管理员');
        return;
      }
      const user = {
        userId: typeof payload === 'string' ? 0 : Number(payload?.userId ?? 0),
        username: typeof payload === 'string' ? username : payload?.username || username,
        departmentId: typeof payload === 'string' ? '' : payload?.departmentId || '',
        role: typeof payload === 'string' ? 'MEMBER' : payload?.role || 'MEMBER',
        token,
      };
      setAuth(user, token);
      message.success('登录成功');
      navigate(homeForRole(user.role), { replace: true });
    } catch (err: any) {
      const status = err?.response?.status;
      if (status !== 401) message.error(extractError(err, '登录失败'));
    } finally {
      setLoading(false);
    }
  };

  const onRegister = async (values: RagRegisterRequest) => {
    setLoading(true);
    try {
      await authApi.register(values);
      message.success('注册成功，请登录');
      setView('login');
    } catch (err: any) {
      message.error(extractError(err, '注册失败'));
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="min-h-screen flex items-center justify-center bg-gradient-to-br from-slate-900 via-indigo-950 to-slate-900 px-4">
      <Card className="w-full max-w-[440px] shadow-2xl !rounded-2xl">
        <div className="text-center mb-6">
          <div className="text-2xl font-bold text-gray-800">统一智能助手</div>
          <Typography.Text type="secondary">
            一个账号，直接提问；系统自动判断查文档还是查数据
          </Typography.Text>
        </div>

        <Segmented
          block
          className="mb-6"
          value={view}
          onChange={(v) => setView(v as View)}
          options={[
            { label: '登录', value: 'login' },
            { label: '注册', value: 'register' },
          ]}
        />

        {view === 'login' ? (
          <Form name="login" size="large" onFinish={onLogin} autoComplete="off">
            <Form.Item
              name="username"
              rules={[{ required: true, message: '请输入用户名' }, { max: 50, message: '用户名最多 50 个字符' }]}
            >
              <Input prefix={<UserOutlined />} placeholder="用户名" />
            </Form.Item>
            <Form.Item
              name="password"
              rules={[{ required: true, message: '请输入密码' }]}
            >
              <Input.Password prefix={<LockOutlined />} placeholder="密码" />
            </Form.Item>
            <Button type="primary" htmlType="submit" block loading={loading}>
              登录
            </Button>
          </Form>
        ) : (
          <Form name="register" size="large" onFinish={onRegister} autoComplete="off">
            <Form.Item
              name="username"
              rules={[
                { required: true, message: '请输入用户名' },
                { pattern: /^[a-zA-Z][a-zA-Z0-9_]{3,19}$/, message: '4-20 位，字母开头，可含数字/下划线' },
              ]}
            >
              <Input prefix={<UserOutlined />} placeholder="用户名" />
            </Form.Item>
            <Form.Item
              name="password"
              rules={[
                { required: true, message: '请输入密码' },
                { pattern: /^(?=.*[A-Za-z])(?=.*\d).{8,32}$/, message: '8-32 位，至少包含字母和数字' },
              ]}
            >
              <Input.Password prefix={<LockOutlined />} placeholder="密码" />
            </Form.Item>
            <Form.Item
              name="confirmPassword"
              dependencies={['password']}
              rules={[
                { required: true, message: '请确认密码' },
                ({ getFieldValue }) => ({
                  validator(_, value) {
                    if (!value || getFieldValue('password') === value) return Promise.resolve();
                    return Promise.reject(new Error('两次密码不一致'));
                  },
                }),
              ]}
            >
              <Input.Password prefix={<LockOutlined />} placeholder="确认密码" />
            </Form.Item>
            <Form.Item name="departmentId" initialValue="HR" rules={[{ required: true }]}>
              <Select
                options={[
                  { label: 'HR 部门', value: 'HR' },
                  { label: 'TECH 部门', value: 'TECH' },
                ]}
              />
            </Form.Item>
            <Button type="primary" htmlType="submit" block loading={loading}>
              注册
            </Button>
          </Form>
        )}

        <div className="mt-6 pt-4 border-t border-gray-100">
          <div className="text-xs text-gray-400 mb-2">演示账号（密码均为 demo123）</div>
          <div className="grid grid-cols-1 gap-1.5">
            {DEMO_ACCOUNTS.map((item) => (
              <div key={item.username} className="flex items-center gap-2 text-xs text-gray-600">
                <Tag color="blue" className="!m-0">{item.username}</Tag>
                <span>{item.role}</span>
                <span className="text-gray-400">· {item.desc}</span>
              </div>
            ))}
          </div>
        </div>
      </Card>
    </div>
  );
}
