type Period = { month?: string; demoFallback?: boolean };
type CreatedBatch = { month?: string; total?: number | string; lineCount?: number; status?: string };

export function canReviewPeriod(requested: string, response?: Period | null) {
  return /^\d{4}-(0[1-9]|1[0-2])$/.test(requested)
    && response?.month === requested && response.demoFallback === false;
}

// A draft can outlive the page. Never submit it from a stale candidate preview.
export function matchesPreview(batch: CreatedBatch, month: string, total: number, count: number) {
  return batch.month === month && batch.status === 'DRAFT' && batch.lineCount === count && count > 0
    && total > 0 && Number.isSafeInteger(Math.round(total * 100))
    && Math.round(Number(batch.total) * 100) === Math.round(total * 100);
}

export type PayrollLine = { sourceId: number; employeeId: number; payee: string; amount: number | string };
type RawLine = {
  adjustment_id?: number; source_id?: number; employee_id: number; employee_name?: string;
  payee?: string; amount: number | string; source_type?: string;
};
export function reviewLines(rows: RawLine[]): PayrollLine[] {
  return rows.map(r => ({ sourceId: r.adjustment_id ?? r.source_id ?? 0,
    employeeId: r.employee_id, payee: r.payee ?? r.employee_name ?? '', amount: r.amount }));
}

export function sameRecipients(candidates: RawLine[], saved: RawLine[]) {
  if (!candidates.length || candidates.length !== saved.length) return false;
  const expected = new Map(reviewLines(candidates).map(r => [r.sourceId, r]));
  if (expected.size !== saved.length || saved.some(r => r.source_type !== 'ADJUSTMENT')) return false;
  return reviewLines(saved).every(line => {
    const r = expected.get(line.sourceId);
    if (!r || !r.sourceId || !r.employeeId || !r.payee.trim() || r.employeeId !== line.employeeId || r.payee !== line.payee) return false;
    const valid = (v: unknown) => /^-?\d+(?:\.\d{1,2})?$/.test(String(v)) && Number.isSafeInteger(Math.round(Number(v) * 100));
    return valid(line.amount) && valid(r.amount) && Number(line.amount) === Number(r.amount) && expected.delete(line.sourceId);
  });
}
