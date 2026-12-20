import { describe, expect, it } from 'vitest';
import { canReviewPeriod, matchesPreview } from './payrollReview';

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
