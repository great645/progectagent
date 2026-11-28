-- V8 补充 2026 年 9—11 月财务数据，让应收账龄和趋势更接近真实经营
INSERT INTO public.fin_invoice (invoice_no, customer_id, drug_id, amount, tax_amount, issue_date, due_date, paid_amount, status)
VALUES
    ('INV-2026-025', 1, 8, 210000, 27300, '2026-09-12', '2026-12-15', 0, 'ISSUED'),
    ('INV-2026-026', 2, 15, 128000, 16640, '2026-09-25', '2026-12-20', 50000, 'PARTIAL'),
    ('INV-2026-027', 9, 1, 260000, 33800, '2026-10-08', '2026-11-30', 0, 'ISSUED'),
    ('INV-2026-028', 10, 2, 185000, 24050, '2026-10-15', '2026-12-10', 185000, 'PAID'),
    ('INV-2026-029', 3, 12, 76000, 9880, '2026-10-22', '2026-12-25', 0, 'ISSUED'),
    ('INV-2026-030', 4, 18, 42000, 5460, '2026-10-30', '2026-11-20', 0, 'OVERDUE'),
    ('INV-2026-031', 11, 16, 56000, 7280, '2026-11-05', '2026-12-31', 0, 'ISSUED'),
    ('INV-2026-032', 5, 6, 98000, 12740, '2026-11-12', '2026-11-15', 30000, 'PARTIAL')
ON CONFLICT (invoice_no) DO NOTHING;

INSERT INTO public.fin_payment (payment_no, invoice_id, amount, payment_date, method)
SELECT 'PAY-2026-010', id, 50000, '2026-11-10', 'BANK'
FROM public.fin_invoice WHERE invoice_no = 'INV-2026-026'
ON CONFLICT (payment_no) DO NOTHING;

INSERT INTO public.fin_payment (payment_no, invoice_id, amount, payment_date, method)
SELECT 'PAY-2026-011', id, 30000, '2026-11-20', 'BANK'
FROM public.fin_invoice WHERE invoice_no = 'INV-2026-032'
ON CONFLICT (payment_no) DO NOTHING;
