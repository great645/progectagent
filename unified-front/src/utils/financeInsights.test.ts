import { describe, expect, it } from 'vitest';
import {
  aggregateSalesRows,
  buildApSummary,
  buildArSummary,
  buildPayrollSummary,
  buildResponsibilityCenters,
  buildTobSummary,
  normalizePerfRow,
  recentMonths,
} from './financeInsights';

describe('financeInsights 降级与派生', () => {
  it('新字段缺失时不报错并返回空/派生结果', () => {
    expect(buildResponsibilityCenters({})).toEqual([]);
    expect(buildResponsibilityCenters(null)).toEqual([]);

    const ar = buildArSummary({ receivable: 184000, overdue: 3000, collected: 621953, collectionRate: 77.17, aging: [] });
    expect(ar.receivable).toBe(184000);
    expect(ar.overdue).toBe(3000);
    expect(ar.fromBackend).toBe(false);

    const ap = buildApSummary(
      { apPayables: [{ id: 1, amount: 100, paid_amount: 0, due_date: '2020-01-01', status: 'OPEN' }] },
      null,
      '2026-12-16',
    );
    expect(ap.unpaid).toBe(100);
    expect(ap.overdue).toBe(100);
    expect(ap.overdueCount).toBe(1);

    const pay = buildPayrollSummary(
      { payrollAdjustments: [{ id: 1, amount: 100, status: 'PENDING_FINANCE' }], paymentPlans: [{ id: 1 }] },
      { summary: { approvedUnpaid: 800, candidateCount: 1, inTransitAmount: 884.37 }, candidates: [{}], batches: [] },
    );
    expect(pay.pendingAdjustmentCount).toBe(1);
    expect(pay.pendingAdjustmentAmount).toBe(100);
    expect(pay.approvedUnpaid).toBe(800);
    expect(pay.plans).toHaveLength(1);

    const tob = buildTobSummary({}, null);
    expect(tob.source).toBeNull();
    expect(tob.rows).toEqual([]);
    expect(tob.salesAmount).toBeUndefined();
  });

  it('优先使用后端新增汇总字段', () => {
    const centers = buildResponsibilityCenters({
      byResponsibilityCenter: [
        {
          code: 'RC-01',
          name: '华东利润中心',
          type: 'PROFIT',
          manager: '李明',
          revenue: 1000,
          cost: 600,
          expense: 100,
          receivable: 200,
          payable: 80,
          budgetAmount: 200,
          budgetActual: 150,
          executionRate: 75,
        },
      ],
    });
    expect(centers).toHaveLength(1);
    expect(centers[0].grossProfit).toBe(400);
    expect(centers[0].grossMargin).toBe(40);
    expect(centers[0].manager).toBe('李明');

    const ap = buildApSummary(
      { apSummary: { totalAmount: 500, unpaid: 300, paid: 200, overdue: 50, count: 3 } },
      [{ amount: 999 }],
      '2026-12-16',
    );
    expect(ap.unpaid).toBe(300);
    expect(ap.count).toBe(3);
    expect(ap.fromBackend).toBe(true);

    const pay = buildPayrollSummary({
      payrollSummary: { pendingAdjustmentCount: 2, approvedUnpaid: 1234.5, paidAmount: 5000, batchCount: 4 },
    });
    expect(pay.pendingAdjustmentCount).toBe(2);
    expect(pay.approvedUnpaid).toBe(1234.5);
    expect(pay.paidAmount).toBe(5000);
    expect(pay.batchCount).toBe(4);
    expect(pay.fromBackend).toBe(true);

    const tob = buildTobSummary({
      tobPerformance: {
        summary: { salesAmount: 805953, targetAmount: 889218, achievementRate: 90.64, grossMargin: 46.51 },
        rows: [{ repName: '张三', regionName: '华东区', salesAmount: 100, costAmount: 60, targetAmount: 80 }],
      },
    });
    expect(tob.source).toBe('overview');
    expect(tob.salesAmount).toBe(805953);
    expect(tob.grossMargin).toBe(46.51);
    expect(tob.rows).toHaveLength(1);
    expect(tob.rows[0].grossMargin).toBe(40);
  });

  it('销售绩效行归一并聚合（退货/客户归属/状态/试算）', () => {
    const rows = [
      normalizePerfRow({
        repId: 1,
        repName: '张三',
        regionName: '华东区',
        salesAmount: 100,
        costAmount: 60,
        targetAmount: 80,
        collected: 50,
        bonusAmount: 10,
        bonusSource: 'PERSISTED',
        bonusStatus: 'CALCULATED',
        bonusFinal: true,
        grade: 'A',
        score: 90,
        scoreGrade: 'A',
        customerNames: ['客户甲', '客户乙'],
        returnAmount: 5,
      }),
      normalizePerfRow({
        repId: 2,
        repName: '李四',
        regionName: '华东区',
        salesAmount: 200,
        costAmount: 100,
        targetAmount: 100,
        collected: 200,
        bonusAmount: 20,
        bonusSource: 'TRIAL',
        bonusStatus: 'NOT_GENERATED',
        bonusFinal: false,
        customerCount: 3,
      }),
    ];
    expect(rows[0].customerAttribution).toBe('客户甲、客户乙');
    expect(rows[1].customerAttribution).toBe('3 家客户');
    expect(rows[0].returnRate).toBe(5);
    expect(rows[0].bonusStatusLabel).toBe('已生成快照');
    expect(rows[1].bonusStatusLabel).toBe('试算 · 未生成');

    const agg = aggregateSalesRows(rows);
    expect(agg.salesAmount).toBe(300);
    expect(agg.targetAmount).toBe(180);
    expect(agg.achievementRate).toBe(166.67);
    expect(agg.grossMargin).toBe(46.67);
    expect(agg.collectionRate).toBe(83.33);
    expect(agg.returnAmount).toBe(5);
    expect(agg.bonusAmount).toBe(30);
    expect(agg.finalCount).toBe(1);
    expect(agg.trialCount).toBe(1);
  });

  it('最近月份选项跨年正确', () => {
    expect(recentMonths('2026-02', 4)).toEqual(['2026-02', '2026-01', '2025-12', '2025-11']);
  });

  it('适配后端 FinanceOverviewService 已落地的新字段命名', () => {
    // 责任中心：actualBudget / actualBudgetExecution / ar / ap / budget / centerType
    const centers = buildResponsibilityCenters({
      byResponsibilityCenter: [
        {
          id: 1,
          code: 'RC-01',
          name: '华东利润中心',
          centerType: 'PROFIT_CENTER',
          manager: '李明',
          revenue: 1000,
          cost: 600,
          grossProfit: 400,
          grossMargin: 40,
          expense: 100,
          ar: 200,
          ap: 50,
          budget: 200,
          actualBudget: 150,
          actualBudgetExecution: 75,
        },
      ],
      profitCenterSummary: { centerCount: 1, revenue: 1000, grossProfit: 400, grossMargin: 40 },
    });
    expect(centers[0].budgetAmount).toBe(200);
    expect(centers[0].budgetActual).toBe(150);
    expect(centers[0].executionRate).toBe(75);
    expect(centers[0].receivable).toBe(200);
    expect(centers[0].payable).toBe(50);

    const ar = buildArSummary({
      arSummary: {
        total: 99000,
        invoiceOpenAmount: 100000,
        overdue: 20000,
        overdueCount: 2,
        openCount: 5,
        invoiceCount: 44,
        monthCollected: 30000,
        collectionRate: 60,
        aging: [{ bucket: '未到期', cnt: 3, amount: 79000 }],
      },
      collected: 30000,
    });
    expect(ar.receivable).toBe(99000);
    expect(ar.overdue).toBe(20000);
    expect(ar.collected).toBe(30000);
    expect(ar.collectionRate).toBe(60);
    expect(ar.fromBackend).toBe(true);

    const ap = buildApSummary({
      apSummary: {
        total: 500000,
        paid: 100000,
        unpaid: 400000,
        overdue: 150000,
        payableCount: 10,
        openCount: 6,
        overdueCount: 2,
      },
    });
    expect(ap.totalAmount).toBe(500000);
    expect(ap.unpaid).toBe(400000);
    expect(ap.paid).toBe(100000);
    expect(ap.overdue).toBe(150000);
    expect(ap.count).toBe(10);
    expect(ap.unpaidCount).toBe(6);
    expect(ap.overdueCount).toBe(2);

    const pay = buildPayrollSummary({
      payrollSummary: {
        month: '2026-11',
        pendingApprovalCount: 3,
        pendingFinanceCount: 2,
        pendingManagementCount: 1,
        approvedCount: 4,
        approvedUnpaidCount: 2,
        approvedUnpaidAmount: 1200,
        paymentBatchSummary: { count: 2, totalAmount: 3000, paidAmount: 1000, inTransitAmount: 2000 },
        paymentBatches: [
          { id: 1, batchNo: 'PAYB-1', status: 'DISPATCHED', totalAmount: 2000, lineCount: 3 },
          { id: 2, batchNo: 'PAYB-2', status: 'PAID', totalAmount: 1000, lineCount: 1 },
        ],
      },
    });
    expect(pay.pendingAdjustmentCount).toBe(3);
    expect(pay.pendingFinanceCount).toBe(2);
    expect(pay.pendingManagementCount).toBe(1);
    expect(pay.approvedUnpaid).toBe(1200);
    expect(pay.approvedUnpaidCount).toBe(2);
    expect(pay.paidAmount).toBe(1000);
    expect(pay.inTransitAmount).toBe(2000);
    expect(pay.batchCount).toBe(2);
    expect(pay.batches[0].batch_no).toBe('PAYB-1');
    expect(pay.batches[0].total_amount).toBe(2000);

    const tob = buildTobSummary({
      tobPerformance: {
        month: '2026-11',
        summary: {
          salesAmount: 805953,
          costAmount: 431089.5,
          grossProfit: 374863.5,
          grossMargin: 46.51,
          collected: 621953,
          collectionRate: 77.17,
          targetAmount: 889218,
          achievementRate: 90.64,
          bonusAmount: 2750.18,
          netBonusAmount: 2630.18,
          clawbackAmount: 120,
          repCount: 8,
          finalBonusCount: 8,
          trialBonusCount: 0,
        },
        returns: { creditNoteCount: 2, creditNoteTotal: 5000 },
        clawbackLedger: { count: 1, amount: 120 },
        rows: [{ repId: 2, repName: '张伟', regionName: '华东区', salesAmount: 100, costAmount: 60, targetAmount: 80 }],
      },
    });
    expect(tob.source).toBe('overview');
    expect(tob.returnAmount).toBe(5000);
    expect(tob.returnCount).toBe(2);
    expect(tob.netBonusAmount).toBe(2630.18);
    expect(tob.clawbackAmount).toBe(120);
    expect(tob.finalCount).toBe(8);
    expect(tob.trialCount).toBe(0);
    expect(tob.rows).toHaveLength(1);
  });
});
