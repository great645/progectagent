-- 历史退货不推测出库明细。新退货按出库行追溯到实际库存。
ALTER TABLE sc.return_order
    ADD COLUMN outbound_batch_id BIGINT REFERENCES sc.outbound_delivery_batch(id),
    ADD COLUMN request_key UUID;
CREATE UNIQUE INDEX uq_return_submission ON sc.return_order(original_delivery_id, request_key)
    WHERE request_key IS NOT NULL;
CREATE INDEX idx_return_shipment_line ON sc.return_order(outbound_batch_id);
