import { describe, expect, it } from 'vitest';
import { canReviewPeriod, matchesPreview, sameRecipients } from './payrollReview';

describe('工资批次提交前核对', () => {
  const month = '2026-09';
  const draft = { month, total: '120.00', lineCount: 2, status: 'DRAFT' };
  it('只能操作明确返回的目标期间', () => {
    expect(canReviewPeriod(month, { month, demoFallback: false })).toBe(true);
    expect(canReviewPeriod(month, { month, demoFallback: true })).toBe(false);
    expect(canReviewPeriod(month, { month })).toBe(false);
    expect(canReviewPeriod('2026-10', { month, demoFallback: false })).toBe(false);
    expect(canReviewPeriod(month, null)).toBe(false);
  });
  it('返回的期间、金额、笔数或状态有变化时不得直接送审', () => {
    expect(matchesPreview(draft, month, 120, 2)).toBe(true);
    for (const change of [{ month: '2026-08' }, { total: '119.99' }, { lineCount: 3 },
      { status: 'PENDING_FINANCE' }, { total: undefined }]) {
      expect(matchesPreview({ ...draft, ...change }, month, 120, 2)).toBe(false);
    }
  });
});

describe('工资来源与收款人逐笔核对', () => {
  const preview = [
    { adjustment_id: 1, employee_id: 7, employee_name: '员工甲', amount: '300.00' },
    { adjustment_id: 2, employee_id: 8, employee_name: '员工乙', amount: '-20.00' },
  ];
  const lines = [
    { source_id: 2, employee_id: 8, payee: '员工乙', amount: -20, source_type: 'ADJUSTMENT' },
    { source_id: 1, employee_id: 7, payee: '员工甲', amount: 300, source_type: 'ADJUSTMENT' },
  ];
  it('不依赖行序，扣款方向与金额一致', () => expect(sameRecipients(preview, lines)).toBe(true));
  it('拒绝总额相同的换人、调包、来源重复、方向变化或精度异常', () => {
    for (const change of [{ employee_id: 9 }, { source_id: 1 }, { payee: '员工丙' },
      { amount: 20 }, { amount: -20.001 }, { source_type: 'OTHER' }]) {
      expect(sameRecipients(preview, [{ ...lines[0], ...change }, lines[1]])).toBe(false);
    }
    expect(sameRecipients(preview, [{ ...lines[0], amount: -10 }, { ...lines[1], amount: 290 }])).toBe(false);
  });
});
