package com.jiangwei.platform.enterprise.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "sc_inventory", schema = "public")
@Getter
@Setter
@NoArgsConstructor
public class ScInventory {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "warehouse_id", nullable = false)
    private Long warehouseId;
    @Column(name = "drug_id", nullable = false)
    private Long drugId;
    @Column(name = "batch_no", nullable = false, length = 50)
    private String batchNo;
    @Column(nullable = false)
    private Integer quantity;
    @Column(name = "unit_cost", nullable = false, precision = 12, scale = 2)
    private BigDecimal unitCost;
    @Column(name = "production_date")
    private LocalDate productionDate;
    @Column(name = "expiry_date", nullable = false)
    private LocalDate expiryDate;
    @Column(length = 20)
    private String status;
}
