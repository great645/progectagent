import { App, Input } from 'antd';
import type { ReactNode } from 'react';

/** 每次打开确认框独立收集意见，避免不同单据共用一条批注。 */
export function useDecision() {
  const { modal, message } = App.useApp();
  return (action: string, summary: ReactNode, submit: (note: string) => unknown, collectNote = false) => {
    let note = '';
    modal.confirm({
      title: '确认' + action + '？',
      content: <>
        <div className="my-3 break-words">{summary}</div>
        {collectNote && <Input.TextArea rows={3} aria-label="审批意见"
          placeholder="填写本单审批意见，驳回时请说明原因" onChange={event => { note = event.target.value; }} />}
      </>,
      okText: '确认' + action,
      okButtonProps: { danger: /驳回|关闭|红冲|风险/.test(action) },
      cancelText: '返回核对',
      maskClosable: false,
      onOk: async () => {
        if (collectNote && action.includes('驳回') && !note.trim()) {
          message.warning('请填写驳回原因，说明需要补充的内容');
          throw new Error('缺少驳回原因');
        }
        await submit(note.trim());
      },
    });
  };
}
