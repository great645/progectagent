package com.jiangwei.platform.enterprise.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "fin_invoice", schema = "public")
@Getter
@Setter
@NoArgsConstructor
public class FinInvoice {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "invoice_no", nullable = false, unique = true, length = 40)
    private String invoiceNo;
    @Column(name = "customer_id", nullable = false)
    private Long customerId;
    @Column(name = "drug_id", nullable = false)
    private Long drugId;
    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;
    @Column(name = "tax_amount", precision = 14, scale = 2)
    private BigDecimal taxAmount;
    @Column(name = "issue_date", nullable = false)
    private LocalDate issueDate;
    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;
    @Column(name = "paid_amount", precision = 14, scale = 2)
    private BigDecimal paidAmount;
    @Column(nullable = false, length = 20)
    private String status;
    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}
