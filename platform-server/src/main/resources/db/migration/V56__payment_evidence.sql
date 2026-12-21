-- 只补充核对凭据，不把旧批次标记为已有回单，也不改已有金额、状态及来源。
ALTER TABLE fin.payroll_batch
    ADD COLUMN receipt_reference VARCHAR(120),
    ADD COLUMN receipt_amount NUMERIC(14,2),
    ADD COLUMN receipt_user_id BIGINT,
    ADD COLUMN released_lines JSONB,
    ADD CONSTRAINT ck_payroll_receipt_evidence CHECK (
        (receipt_reference IS NULL AND receipt_amount IS NULL AND receipt_user_id IS NULL)
        OR (receipt_reference IS NOT NULL AND btrim(receipt_reference) <> ''
            AND receipt_amount IS NOT NULL AND receipt_amount = total_amount AND receipt_amount > 0
            AND receipt_user_id IS NOT NULL AND status = 'PAID')
    );
CREATE UNIQUE INDEX ux_payroll_receipt_reference ON fin.payroll_batch (lower(btrim(receipt_reference)))
    WHERE receipt_reference IS NOT NULL;

-- 旧记录的 reference 未强制唯一，保留原文。新核销按应付单和回执号去重。
ALTER TABLE fin.ap_payment ADD COLUMN receipt_key VARCHAR(120);
CREATE UNIQUE INDEX ux_ap_receipt_per_payable ON fin.ap_payment(payable_id, receipt_key)
    WHERE receipt_key IS NOT NULL;
