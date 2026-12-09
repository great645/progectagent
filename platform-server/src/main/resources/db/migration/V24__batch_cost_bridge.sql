-- V24 批次成本桥接：把销售出库单、出库批次和财务发票连成可追溯链路
INSERT INTO public.fin_invoice
(invoice_no, customer_id, drug_id, amount, tax_amount, issue_date, due_date, paid_amount,
 status, cost_amount, sales_order_id, outbound_delivery_id, rep_id, region_id, profit_center_id, invoice_type)
SELECT 'INV-BATCH-' || o.id,
       1,
       o.product_id,
       o.amount,
       0,
       DATE '2026-11-10',
       DATE '2027-01-09',
       o.amount,
       'PAID',
       COALESCE((SELECT SUM(b.quantity * b.unit_cost) FROM sc.outbound_delivery_batch b WHERE b.delivery_id = d.id), 0),
       o.id,
       d.id,
       o.rep_id,
       o.region_id,
       o.region_id,
       'AR'
FROM sales.sales_order o
JOIN sc.outbound_delivery d ON d.sales_order_id = o.id
WHERE NOT EXISTS (SELECT 1 FROM public.fin_invoice i WHERE i.invoice_no = 'INV-BATCH-' || o.id);

-- 财务视角检查：发票成本必须能追溯到出库批次
UPDATE public.fin_invoice i
SET outbound_delivery_id = d.id,
    sales_order_id = d.sales_order_id,
    cost_amount = COALESCE((SELECT SUM(b.quantity * b.unit_cost)
                            FROM sc.outbound_delivery_batch b WHERE b.delivery_id = d.id), i.cost_amount)
FROM sc.outbound_delivery d
WHERE i.sales_order_id = d.sales_order_id
  AND i.outbound_delivery_id IS NULL;

-- 为新增批次发票补充对应销售代表目标（按实际收入上浮 10%，保留已有目标差异）
INSERT INTO perf.sales_target_plan
(period_month, region_id, rep_id, target_revenue, target_profit, target_collection)
SELECT DATE '2026-11-01', i.region_id, i.rep_id,
       ROUND(SUM(i.amount) * 1.10, 2),
       ROUND(SUM(i.cost_amount) * 1.12, 2),
       ROUND(SUM(i.amount) * 0.85, 2)
FROM public.fin_invoice i
WHERE to_char(i.issue_date, 'YYYY-MM') = '2026-11' AND i.rep_id IS NOT NULL
  AND NOT EXISTS (
      SELECT 1 FROM perf.sales_target_plan t
      WHERE to_char(t.period_month, 'YYYY-MM') = '2026-11' AND t.rep_id = i.rep_id
  )
GROUP BY i.region_id, i.rep_id;
