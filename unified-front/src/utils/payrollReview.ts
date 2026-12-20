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
