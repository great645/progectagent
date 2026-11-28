package com.jiangwei.platform.enterprise.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "fin_expense", schema = "public")
@Getter
@Setter
@NoArgsConstructor
public class FinExpense {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "expense_no", nullable = false, unique = true, length = 40)
    private String expenseNo;
    @Column(name = "department_code", nullable = false, length = 20)
    private String departmentCode;
    @Column(nullable = false, length = 30)
    private String category;
    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal amount;
    @Column(name = "expense_date", nullable = false)
    private LocalDate expenseDate;
    @Column(length = 20)
    private String status;
    @Column(name = "submitted_by", length = 50)
    private String submittedBy;
}
