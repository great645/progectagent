package com.jiangwei.platform.enterprise.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "fin_budget", schema = "public")
@Getter
@Setter
@NoArgsConstructor
public class FinBudget {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "department_code", nullable = false, length = 20)
    private String departmentCode;
    @Column(name = "period_month", nullable = false)
    private LocalDate periodMonth;
    @Column(nullable = false, length = 30)
    private String category;
    @Column(name = "budget_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal budgetAmount;
}
