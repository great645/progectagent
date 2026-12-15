import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { App, Button, Card, Form, Input, Tag, Typography } from 'antd';
import { LockOutlined, UserOutlined, ThunderboltOutlined } from '@ant-design/icons';
import { authApi } from '@/api';
import { useAuthStore } from '@/store/useAuthStore';
import { homeForRole } from '@/utils/roleHome';

const DEMO_ACCOUNTS = [
  { username: 'admin', password: 'demo123', role: '系统管理员', desc: '全部模块' },
  { username: 'liujianguo', password: 'liujianguodemo123', role: '管理层', desc: '经营总览/审批' },
  { username: 'chenjing', password: 'chenjingdemo123', role: '财务', desc: '财务与审批' },
  { username: 'wangqiang', password: 'wangqiangdemo123', role: '供应链', desc: '供应链/预警' },
  { username: 'liming', password: 'limingdemo123', role: '销售主管', desc: '销售与预警' },
  { username: 'zhangming', password: 'zhangmingdemo123', role: 'IT 经理', desc: '部门审批' },
  { username: 'xiaoa', password: 'xiaoademo123', role: 'IT 员工', desc: 'OA/晋升申请' },
  { username: 'wangmin', password: 'wangmindemo123', role: 'HR', desc: '组织/员工/审批' },
  { username: 'huangzong', password: 'huangzongdemo123', role: '销售总监', desc: '销售与预警' },
];

export default function LoginPage() {
  const [loading, setLoading] = useState(false);
  const { message } = App.useApp();
  const navigate = useNavigate();
  const setAuth = useAuthStore((s) => s.setAuth);
  const [form] = Form.useForm();

  const extractError = (err: any, fallback: string) => {
    const data = err?.response?.data;
    if (typeof data === 'string' && data) return data;
    if (data?.message) return data.message;
    return err?.message || fallback;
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

  return (
    <div className="min-h-screen bg-[#f3f6fb] flex items-center justify-center p-6">
      <div className="w-full max-w-5xl grid grid-cols-1 lg:grid-cols-2 gap-0 rounded-xl overflow-hidden shadow-2xl border border-slate-200 bg-white">
        <div className="relative bg-gradient-to-br from-[#061b4f] via-[#0a2e78] to-[#0b4bb7] p-10 text-white overflow-hidden">
          <div className="absolute -right-20 -top-20 w-72 h-72 rounded-full bg-blue-400/20 blur-2xl" />
          <div className="relative z-10">
            <div className="flex items-center gap-2 text-blue-100 text-sm font-semibold">
              <ThunderboltOutlined /> 中华人康医药 · 经营管控平台
            </div>
            <h1 className="text-3xl font-bold mt-8 leading-tight">让经营数据<br />回到业务现场</h1>
            <p className="mt-4 text-blue-100/90 text-sm leading-7">
              终端流向、两票制、供应链、财务与绩效、OA 审批一体化。
              所有审批落到具体员工，所有操作留痕可追溯。
            </p>
            <div className="mt-8 flex flex-wrap gap-2 text-xs">
              <span className="rounded border border-blue-300/30 bg-blue-900/20 px-2 py-1">业务管控</span>
              <span className="rounded border border-blue-300/30 bg-blue-900/20 px-2 py-1">多级审批</span>
              <span className="rounded border border-blue-300/30 bg-blue-900/20 px-2 py-1">数据留痕</span>
            </div>
          </div>
        </div>

        <div className="p-8 lg:p-10">
          <Typography.Title level={3} className="!mb-1">登录</Typography.Title>
          <div className="text-sm text-slate-500 mb-6">使用员工账号登录；账号为姓名拼音，初始密码为拼音 + demo123。</div>
          <Form form={form} layout="vertical" onFinish={onLogin} autoComplete="off">
            <Form.Item name="username" label="登录账号" rules={[{ required: true, message: '请输入登录账号' }]}>
              <Input size="large" prefix={<UserOutlined />} placeholder="例如：xiaoa" />
            </Form.Item>
            <Form.Item name="password" label="密码" rules={[{ required: true, message: '请输入密码' }]}>
              <Input.Password size="large" prefix={<LockOutlined />} placeholder="例如：xiaoademo123" />
            </Form.Item>
            <Button type="primary" size="large" htmlType="submit" block loading={loading}>
              登录
            </Button>
          </Form>

          <div className="mt-6 text-xs text-slate-400 mb-2">演示账号（点击可填入）</div>
          <div className="grid grid-cols-1 gap-1 max-h-56 overflow-y-auto pr-1">
            {DEMO_ACCOUNTS.map((a) => (
              <button
                key={a.username}
                type="button"
                onClick={() => {
                  form.setFieldsValue({ username: a.username, password: a.password });
                }}
                className="flex items-center justify-between rounded border border-slate-200 px-3 py-2 text-left text-xs hover:bg-blue-50 hover:border-blue-200"
              >
                <span className="flex items-center gap-2">
                  <b className="text-slate-700">{a.username}</b>
                  <Tag className="!m-0 !text-[10px]">{a.role}</Tag>
                </span>
                <span className="text-slate-400">{a.desc}</span>
              </button>
            ))}
          </div>
          <div className="mt-4 text-xs text-slate-400">
            新员工账号由 HR、所属部门负责人或 P7 以上员工创建，登录页不开放自助注册。
          </div>
        </div>
      </div>
    </div>
  );
}
