import { useState, useEffect } from 'react';
import { useNavigate } from 'react-router-dom';
import { App, Button, Form, Input, Tag } from 'antd';
import { LockOutlined, UserOutlined } from '@ant-design/icons';
import { authApi } from '@/api';
import { useAuthStore } from '@/store/useAuthStore';
import { homeForRole } from '@/utils/roleHome';

const DEMO_ACCOUNTS = [
  { username: 'admin', password: '', role: '系统管理员', desc: '需输入管理员密码' },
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

  useEffect(() => {
    document.title = '员工登录 · 经营管控平台';
  }, [message]);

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
      const body = res.data;
      if (typeof body?.code !== 'number') {
        message.error('登录接口返回异常，请检查后端服务与代理配置');
        return;
      }
      if (body.code !== 200) {
        message.error(body.message || '登录未通过，请核对账号和密码');
        return;
      }
      const payload = body.data;
      const token = typeof payload === 'string' ? payload : payload?.token;
      if (typeof token !== 'string' || !token.trim()) {
        message.error('登录接口未返回有效会话，请联系管理员');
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
      if (status === 401) message.error('用户名或密码错误');
      else message.error(extractError(err, '登录失败'));
    } finally {
      setLoading(false);
    }
  };

  return (
    <main className="login-screen">
      <section className="login-panel">
        <div className="brand"><img src="/brand.svg" width="30" alt="" />中华人康医药 · 经营管控平台</div>
        <h1>员工登录</h1>
        <p className="mb-5 text-slate-600">登录后将进入与您岗位对应的工作台。</p>
        <Form form={form} layout="vertical" onFinish={onLogin} autoComplete="on">
            <Form.Item name="username" label="登录账号" rules={[{ required: true, message: '请输入登录账号' }]}>
              <Input size="large" prefix={<UserOutlined />} autoComplete="username" placeholder="请输入员工账号" />
            </Form.Item>
            <Form.Item name="password" label="密码" rules={[{ required: true, message: '请输入密码' }]}>
              <Input.Password size="large" prefix={<LockOutlined />} autoComplete="current-password" placeholder="请输入密码" />
            </Form.Item>
            <Button type="primary" size="large" htmlType="submit" block loading={loading}>
              登录
            </Button>
          </Form>

          <details><summary>使用演示账号 · 按角色填入</summary>
          <div className="grid grid-cols-1 gap-1 max-h-56 overflow-y-auto pr-1">
            {DEMO_ACCOUNTS.map((a) => (
              <button
                key={a.username}
                type="button"
                onClick={() => {
                  message.info(a.password ? a.role + "账号已填入，请点击登录" : "请输入已设置的管理员密码");
                  form.setFieldsValue({ username: a.username, password: a.password });
                }}
                className="flex items-center justify-between rounded border border-slate-200 px-3 py-2 text-left text-xs hover:bg-emerald-50 hover:border-emerald-200"
              >
                <span className="flex items-center gap-2">
                  <b className="text-slate-700">{a.username}</b>
                  <Tag className="!m-0 !text-[10px]">{a.role}</Tag>
                </span>
                <span className="text-slate-600">{a.desc}</span>
              </button>
            ))}
          </div>
          </details>
          <p className="text-xs text-slate-500 mt-4">需要新账号或调整权限，请联系部门负责人或人力资源。</p>
      </section>
    </main>
  );
}
