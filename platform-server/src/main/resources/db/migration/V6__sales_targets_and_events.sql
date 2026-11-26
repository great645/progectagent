-- 销售目标与事件知识库：支撑六项指标和事件感知归因
CREATE TABLE IF NOT EXISTS sales.sales_target (
    id            BIGSERIAL PRIMARY KEY,
    region_id     BIGINT NOT NULL REFERENCES sales.sales_region(id),
    target_month  DATE NOT NULL,
    target_amount NUMERIC(14, 2) NOT NULL,
    UNIQUE (region_id, target_month)
);

-- 演示数据：按月区域实际销售额的 110% 生成目标；真实环境可改为人工维护
INSERT INTO sales.sales_target (region_id, target_month, target_amount)
SELECT region_id,
       date_trunc('month', order_date)::date,
       round(sum(amount) * 1.10, 2)
FROM sales.sales_order
WHERE status = 'COMPLETED'
GROUP BY region_id, date_trunc('month', order_date)
ON CONFLICT (region_id, target_month) DO NOTHING;

CREATE TABLE IF NOT EXISTS sales.sales_event (
    id               BIGSERIAL PRIMARY KEY,
    title            VARCHAR(120) NOT NULL,
    event_type       VARCHAR(30) NOT NULL,   -- PROMOTION / HOLIDAY / PRICE / SUPPLY / POLICY
    description      TEXT,
    region_id        BIGINT REFERENCES sales.sales_region(id),
    product_category VARCHAR(50),
    start_date       DATE NOT NULL,
    end_date         DATE NOT NULL,
    UNIQUE (title, start_date)
);

INSERT INTO sales.sales_event
    (title, event_type, description, region_id, product_category, start_date, end_date)
VALUES
    ('双11大促', 'PROMOTION', '全渠道双11促销，订单集中释放，销售额短期冲高', NULL, NULL, '2025-11-01', '2025-11-15'),
    ('春节假期', 'HOLIDAY', '春节前后物流与客户下单节奏变化，部分区域订单延后', NULL, NULL, '2026-02-01', '2026-02-20'),
    ('华东区渠道政策调整', 'POLICY', '华东区经销商返利政策调整，渠道进货节奏受到影响', 1, NULL, '2026-03-01', '2026-03-31'),
    ('华北区竞品降价', 'PRICE', '竞品在华北区下调主力数码产品价格，形成价格冲击', 3, '数码产品', '2026-03-01', '2026-03-31'),
    ('华南区家电断供', 'SUPPLY', '华南区部分家用电器供应紧张，出现缺货和订单延后', 2, '家用电器', '2026-04-01', '2026-04-20')
ON CONFLICT (title, start_date) DO NOTHING;
