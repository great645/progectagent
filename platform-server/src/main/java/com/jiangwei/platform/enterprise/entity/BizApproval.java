package com.jiangwei.platform.enterprise.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "biz_approval", schema = "public")
@Getter
@Setter
@NoArgsConstructor
public class BizApproval {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "approval_no", nullable = false, unique = true, length = 40)
    private String approvalNo;
    @Column(nullable = false, length = 30)
    private String type;
    @Column(nullable = false, length = 200)
    private String title;
    @Column(length = 50)
    private String applicant;
    @Column(name = "department_code", length = 20)
    private String departmentCode;
    @Column(precision = 14, scale = 2)
    private BigDecimal amount;
    @Column(length = 20)
    private String status;
    @Column(length = 20)
    private String priority;
    @Column(name = "submitted_at")
    private LocalDateTime submittedAt;
}
