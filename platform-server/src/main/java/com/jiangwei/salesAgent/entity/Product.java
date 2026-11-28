package com.jiangwei.salesAgent.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "product", schema = "sales")
@Getter
@Setter
@NoArgsConstructor
public class Product {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "sku_code", nullable = false, unique = true, length = 50)
    private String skuCode;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(nullable = false, length = 50)
    private String category;   // 药品治疗领域

    @Column(name = "generic_name", length = 120)
    private String genericName;

    @Column(name = "dosage_form", length = 50)
    private String dosageForm;

    @Column(length = 80)
    private String specification;

    @Column(length = 20)
    private String unit;

    @Column(length = 120)
    private String manufacturer;

    @Column(name = "shelf_life_months")
    private Integer shelfLifeMonths;

    @Column(name = "storage_condition", length = 80)
    private String storageCondition;

    @Column(name = "therapeutic_area", length = 50)
    private String therapeuticArea;

    @Column(name = "gmp_certified")
    private Boolean gmpCertified;

    @Column(name = "unit_price", nullable = false, precision = 10, scale = 2)
    private BigDecimal unitPrice;

    @Column(nullable = false, precision = 10, scale = 2)
    private BigDecimal cost;

    @Column(nullable = false, length = 20)
    private String status;     // ACTIVE / INACTIVE

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
