import { describe, expect, it, vi } from 'vitest';
import { confirmedOa } from './oaApi';

vi.mock('./request', () => ({ default: {} }));

describe('OA 写入结果校验', () => {
  it('拒绝 HTTP 成功中携带的业务失败', () => {
    expect(() => confirmedOa({ data: { code: 403, message: '非当前审批人', data: null } })).toThrow('非当前审批人');
  });
  it('缺少单据或流程状态时不报成功', () => {
    for (const data of [null, {}, { id: 2 }, { id: 2, status: 'FAILED' }]) {
      expect(() => confirmedOa({ data: { code: 200, message: '', data } })).toThrow('未收到有效申请结果');
    }
  });
  it.each(['PENDING', 'APPROVED', 'REJECTED'])('保留已确认的 %s 响应', (status) => {
    const response = { data: { code: 200, message: '', data: { id: 2, status } } };
    expect(confirmedOa(response)).toBe(response);
  });
});
