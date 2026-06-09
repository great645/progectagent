package com.jiangwei.salesAgent.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(name = "sa_sales_rep")
@Getter
@Setter
@NoArgsConstructor
public class SalesRep {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 50)
    private String name;

    @Column(name = "region_id", nullable = false)
    private Long regionId;

    @Column(nullable = false, length = 20)
    private String role;   // SALES_REP / SALES_MANAGER / SALES_DIRECTOR

    @Column(length = 100)
    private String email;

    /** 注册用户名（唯一）。演示用户此字段为 null */
    @Column(length = 50, unique = true)
    private String username;

    /** BCrypt 加密后的密码。演示用户此字段为 null */
    @Column(name = "password_hash", length = 100)
    private String passwordHash;

    /** 是否待提权：用户尝试注册 SALES_DIRECTOR/SALES_MANAGER 时降级为 SALES_REP 并置 true */
    @Column(name = "pending_promotion", nullable = false)
    private Boolean pendingPromotion = false;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = LocalDateTime.now();
    }
}
