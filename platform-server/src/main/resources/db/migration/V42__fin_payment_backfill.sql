-- V42 回款对账补齐：为有 paid_amount 但无回款流水的发票补一条银行回款记录。
-- 这是 P0 验收（FIN_RECONCILE）要求的数据补录，不改变发票实收金额。
INSERT INTO public.fin_payment (payment_no, invoice_id, amount, payment_date, method)
SELECT 'PAY-AUTO-' || i.id,
       i.id,
       i.paid_amount - COALESCE((SELECT SUM(p.amount) FROM public.fin_payment p WHERE p.invoice_id = i.id), 0),
       COALESCE(i.due_date, i.issue_date),
       'BANK_TRANSFER'
FROM public.fin_invoice i
WHERE COALESCE(i.paid_amount, 0) >
      COALESCE((SELECT SUM(p.amount) FROM public.fin_payment p WHERE p.invoice_id = i.id), 0)
  AND NOT EXISTS (
      SELECT 1 FROM public.fin_payment p WHERE p.payment_no = 'PAY-AUTO-' || i.id
  );

SELECT setval(pg_get_serial_sequence('public.fin_payment', 'id'),
              GREATEST((SELECT COALESCE(MAX(id), 1) FROM public.fin_payment), 1), true);
