-- V25 成本口径标识 + 全局验收基础
ALTER TABLE public.fin_invoice
    ADD COLUMN IF NOT EXISTS cost_basis VARCHAR(20) DEFAULT 'STANDARD';

UPDATE public.fin_invoice
SET cost_basis = CASE WHEN outbound_delivery_id IS NULL THEN 'STANDARD' ELSE 'BATCH' END
WHERE cost_basis IS NULL OR cost_basis = 'STANDARD';

CREATE INDEX IF NOT EXISTS idx_fin_invoice_outbound ON public.fin_invoice(outbound_delivery_id);
CREATE INDEX IF NOT EXISTS idx_fin_invoice_batch_basis ON public.fin_invoice(cost_basis);
CREATE INDEX IF NOT EXISTS idx_outbound_order ON sc.outbound_delivery(sales_order_id);
