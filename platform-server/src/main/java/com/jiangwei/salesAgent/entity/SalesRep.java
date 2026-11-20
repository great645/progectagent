package com.jiangwei.salesAgent.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

@Entity
@Table(name = "sys_user")
@Getter
@Setter
@NoArgsConstructor
public class SalesRep {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "display_name", nullable = false, length = 50)
    private String name;

    @Column(name = "region_id")
    private Long regionId;

    @Column(nullable = false, length = 20)
    private String role;   // SALES_REP / SALES_MANAGER / SALES_DIRECTOR

    @Column(length = 100)
    private String email;

    /** 登录用户名 */
    @Column(length = 50, unique = true)
    private String username;

    /** BCrypt 加密后的密码 */
    @Column(name = "password_hash", length = 100)
    private String passwordHash;

    /** 是否待提权 */
    @Column(name = "pending_promotion", nullable = false)
    private Boolean pendingPromotion = false;

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        createdAt = now;
        updatedAt = now;
        if (pendingPromotion == null) {
            pendingPromotion = false;
        }
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = LocalDateTime.now();
    }
}
