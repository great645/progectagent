-- V48 Batch2 跨模块财务联动：供应链-财务 AP 三单匹配/付款核销、出库-发票双向关联、退货红冲/奖金追回
-- 说明：不修改 V40-V46；所有结构/数据回补均幂等。

-- ===================== 1) 应付 AP 扩展（GRN/PO 行/发票匹配/付款回执） =====================
ALTER TABLE fin.ap_payable
    ADD COLUMN IF NOT EXISTS grn_id BIGINT REFERENCES sc.inbound_receipt(id),
    ADD COLUMN IF NOT EXISTS grn_line_id BIGINT REFERENCES sc.inbound_receipt_line(id),
    ADD COLUMN IF NOT EXISTS po_line_id BIGINT REFERENCES sc.purchase_order_line(id),
    ADD COLUMN IF NOT EXISTS grn_qty NUMERIC(18,4),
    ADD COLUMN IF NOT EXISTS invoice_qty NUMERIC(18,4),
    ADD COLUMN IF NOT EXISTS invoice_amount NUMERIC(14,2),
    ADD COLUMN IF NOT EXISTS invoice_date DATE,
    ADD COLUMN IF NOT EXISTS match_status VARCHAR(20) DEFAULT 'PENDING_INVOICE',
    ADD COLUMN IF NOT EXISTS match_diff_qty NUMERIC(18,4) DEFAULT 0,
    ADD COLUMN IF NOT EXISTS match_diff_amount NUMERIC(14,2) DEFAULT 0,
    ADD COLUMN IF NOT EXISTS match_note VARCHAR(300),
    ADD COLUMN IF NOT EXISTS match_approved_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS match_approved_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS created_by VARCHAR(80),
    ADD COLUMN IF NOT EXISTS paid_at TIMESTAMP,
    ADD COLUMN IF NOT EXISTS updated_at TIMESTAMP DEFAULT now();

UPDATE fin.ap_payable SET match_status = 'PENDING_INVOICE' WHERE match_status IS NULL;

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint
                   WHERE conname = 'chk_ap_payable_match_status'
                     AND conrelid = 'fin.ap_payable'::regclass) THEN
        ALTER TABLE fin.ap_payable
            ADD CONSTRAINT chk_ap_payable_match_status
                CHECK (match_status IN ('PENDING_INVOICE', 'MATCHED', 'MISMATCH', 'PARTIAL', 'MATCHED_OVERRIDE'));
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uq_ap_payable_grn_line
    ON fin.ap_payable (grn_line_id) WHERE grn_line_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_ap_payable_status_due ON fin.ap_payable (status, due_date);
CREATE INDEX IF NOT EXISTS idx_ap_payable_po ON fin.ap_payable (purchase_order_id);

-- 付款流水（核销）
CREATE TABLE IF NOT EXISTS fin.ap_payment (
    id BIGSERIAL PRIMARY KEY,
    payment_no VARCHAR(60) NOT NULL UNIQUE,
    payable_id BIGINT NOT NULL REFERENCES fin.ap_payable(id),
    amount NUMERIC(14,2) NOT NULL CHECK (amount > 0),
    payment_date DATE NOT NULL DEFAULT CURRENT_DATE,
    method VARCHAR(20) DEFAULT 'BANK',
    reference VARCHAR(120),
    created_by VARCHAR(80),
    created_by_user_id BIGINT,
    created_at TIMESTAMP DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_ap_payment_payable ON fin.ap_payment (payable_id);
CREATE SEQUENCE IF NOT EXISTS fin.ap_payment_no_seq START WITH 10001;

-- ===================== 2) 退货红字贷项（冲减收入/应收） =====================
CREATE TABLE IF NOT EXISTS fin.credit_note (
    id BIGSERIAL PRIMARY KEY,
    credit_note_no VARCHAR(60) NOT NULL UNIQUE,
    return_order_id BIGINT NOT NULL UNIQUE REFERENCES sc.return_order(id),
    invoice_id BIGINT REFERENCES public.fin_invoice(id),
    delivery_id BIGINT REFERENCES sc.outbound_delivery(id),
    customer_id BIGINT REFERENCES public.md_customer(id),
    amount NUMERIC(14,2) NOT NULL CHECK (amount > 0),
    credit_date DATE NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ISSUED',
    reason VARCHAR(300),
    created_by VARCHAR(80),
    created_by_user_id BIGINT,
    created_at TIMESTAMP DEFAULT now(),
    updated_at TIMESTAMP DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_credit_note_date_status ON fin.credit_note (credit_date, status);
CREATE INDEX IF NOT EXISTS idx_credit_note_invoice ON fin.credit_note (invoice_id);
CREATE SEQUENCE IF NOT EXISTS fin.credit_note_no_seq START WITH 10001;

-- 追回台账来源幂等键
ALTER TABLE perf.bonus_clawback_ledger
    ADD COLUMN IF NOT EXISTS source_type VARCHAR(40),
    ADD COLUMN IF NOT EXISTS source_id BIGINT;
CREATE UNIQUE INDEX IF NOT EXISTS uq_clawback_ledger_source
    ON perf.bonus_clawback_ledger (source_type, source_id)
    WHERE source_type IS NOT NULL;

-- ===================== 3) 数据回补：出库单 ↔ 发票双向关联 =====================
UPDATE sc.outbound_delivery d
SET invoice_id = i.id
FROM public.fin_invoice i
WHERE i.outbound_delivery_id = d.id
  AND d.invoice_id IS NULL;

UPDATE public.fin_invoice i
SET outbound_delivery_id = d.id
FROM sc.outbound_delivery d
WHERE d.invoice_id = i.id
  AND i.outbound_delivery_id IS NULL;

CREATE INDEX IF NOT EXISTS idx_fin_invoice_outbound_delivery
    ON public.fin_invoice (outbound_delivery_id) WHERE outbound_delivery_id IS NOT NULL;

-- ===================== 4) 数据回补：已放行 GRN 行生成应付 =====================
INSERT INTO fin.ap_payable
(payable_no, supplier_id, purchase_order_id, grn_id, grn_line_id, po_line_id, invoice_no,
 grn_qty, amount, paid_amount, due_date, status, match_status, created_by, created_at, updated_at)
SELECT 'AP-GRN-' || rl.id,
       r.supplier_id,
       COALESCE(pol.po_id, r.purchase_order_id),
       r.id,
       rl.id,
       rl.po_line_id,
       NULL,
       COALESCE(rl.accepted_qty, rl.quantity, 0),
       ROUND(COALESCE(rl.accepted_qty, rl.quantity, 0) * COALESCE(rl.unit_cost, pol.unit_cost, 0), 2),
       0,
       COALESCE(po.expected_date, COALESCE(r.released_at, r.created_at, now())::date + 30),
       'OPEN',
       'PENDING_INVOICE',
       COALESCE(r.created_by, 'system'),
       now(),
       now()
FROM sc.inbound_receipt_line rl
JOIN sc.inbound_receipt r ON r.id = rl.receipt_id
LEFT JOIN sc.purchase_order_line pol ON pol.id = rl.po_line_id
LEFT JOIN public.sc_purchase_order po ON po.id = COALESCE(pol.po_id, r.purchase_order_id)
WHERE (COALESCE(r.status, '') = 'RELEASED' OR COALESCE(r.quality_status, '') = 'RELEASED')
  AND COALESCE(rl.quality_status, 'RELEASED') = 'RELEASED'
  AND COALESCE(rl.accepted_qty, rl.quantity, 0) > 0
  AND NOT EXISTS (SELECT 1 FROM fin.ap_payable a WHERE a.grn_line_id = rl.id)
  AND NOT EXISTS (SELECT 1 FROM fin.ap_payable a WHERE a.payable_no = 'AP-GRN-' || rl.id);

-- PO 已收数量的行状态随已放行 GRN 对齐
UPDATE sc.purchase_order_line pol
SET received_qty = COALESCE((
        SELECT SUM(COALESCE(rl.accepted_qty, 0))
        FROM sc.inbound_receipt_line rl
        JOIN sc.inbound_receipt r ON r.id = rl.receipt_id
        WHERE rl.po_line_id = pol.id
          AND COALESCE(rl.quality_status, 'RELEASED') = 'RELEASED'
          AND COALESCE(r.status, '') <> 'REJECTED'
    ), pol.received_qty),
    status = CASE
        WHEN COALESCE((
            SELECT SUM(COALESCE(rl.accepted_qty, 0))
            FROM sc.inbound_receipt_line rl
            JOIN sc.inbound_receipt r ON r.id = rl.receipt_id
            WHERE rl.po_line_id = pol.id
              AND COALESCE(rl.quality_status, 'RELEASED') = 'RELEASED'
              AND COALESCE(r.status, '') <> 'REJECTED'
        ), 0) >= pol.quantity THEN 'RECEIVED'
        WHEN COALESCE((
            SELECT SUM(COALESCE(rl.accepted_qty, 0))
            FROM sc.inbound_receipt_line rl
            JOIN sc.inbound_receipt r ON r.id = rl.receipt_id
            WHERE rl.po_line_id = pol.id
              AND COALESCE(rl.quality_status, 'RELEASED') = 'RELEASED'
              AND COALESCE(r.status, '') <> 'REJECTED'
        ), 0) > 0 THEN 'PARTIAL'
        ELSE pol.status END,
    updated_at = now()
WHERE pol.received_qty = 0
  AND EXISTS (
      SELECT 1 FROM sc.inbound_receipt_line rl
      JOIN sc.inbound_receipt r ON r.id = rl.receipt_id
      WHERE rl.po_line_id = pol.id
        AND COALESCE(rl.quality_status, 'RELEASED') = 'RELEASED'
        AND COALESCE(r.status, '') <> 'REJECTED'
  );
