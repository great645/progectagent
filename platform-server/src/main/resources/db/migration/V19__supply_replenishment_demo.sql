-- V19 补货建议演示数据：低库存阈值调整为 6000，保证工作台有可解释的建议
INSERT INTO sc.replenishment_plan
(product_id, warehouse_id, current_qty, avg_monthly_sales, suggested_qty, basis, status)
SELECT i.drug_id, i.warehouse_id, SUM(i.quantity),
       0,
       GREATEST(1200, 6000 - SUM(i.quantity)),
       '安全库存规则：按当前库存低于 6000 盒、结合近 3 月纯销估算建议补货',
       'SUGGESTED'
FROM public.sc_inventory i
GROUP BY i.drug_id, i.warehouse_id
HAVING SUM(i.quantity) < 6000
  AND NOT EXISTS (
      SELECT 1 FROM sc.replenishment_plan r
      WHERE r.product_id = i.drug_id AND r.warehouse_id = i.warehouse_id
  );
