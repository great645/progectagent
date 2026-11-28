package com.jiangwei.platform.enterprise.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "md_customer", schema = "public")
@Getter
@Setter
@NoArgsConstructor
public class MdCustomer {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true, length = 30)
    private String code;
    @Column(nullable = false, length = 120)
    private String name;
    @Column(nullable = false, length = 30)
    private String type;
    @Column(length = 30)
    private String region;
    @Column(name = "credit_limit", precision = 14, scale = 2)
    private BigDecimal creditLimit;
    @Column(name = "payment_terms_days")
    private Integer paymentTermsDays;
    @Column(length = 50)
    private String contact;
    @Column(length = 30)
    private String phone;
    @Column(length = 20)
    private String status;
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}
