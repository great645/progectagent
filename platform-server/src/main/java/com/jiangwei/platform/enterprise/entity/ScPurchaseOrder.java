package com.jiangwei.platform.enterprise.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "sc_purchase_order", schema = "public")
@Getter
@Setter
@NoArgsConstructor
public class ScPurchaseOrder {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "po_no", nullable = false, unique = true, length = 40)
    private String poNo;
    @Column(name = "supplier_id", nullable = false)
    private Long supplierId;
    @Column(name = "drug_id", nullable = false)
    private Long drugId;
    @Column(nullable = false)
    private Integer quantity;
    @Column(name = "unit_cost", nullable = false, precision = 12, scale = 2)
    private BigDecimal unitCost;
    @Column(name = "order_date", nullable = false)
    private LocalDate orderDate;
    @Column(name = "expected_date")
    private LocalDate expectedDate;
    @Column(name = "received_qty")
    private Integer receivedQty;
    @Column(length = 20)
    private String status;
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}
