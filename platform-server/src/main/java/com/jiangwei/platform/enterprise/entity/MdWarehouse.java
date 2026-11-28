package com.jiangwei.platform.enterprise.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "md_warehouse", schema = "public")
@Getter
@Setter
@NoArgsConstructor
public class MdWarehouse {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true, length = 30)
    private String code;
    @Column(nullable = false, length = 120)
    private String name;
    @Column(length = 120)
    private String location;
    @Column(length = 30)
    private String type;
    private Integer capacity;
    @Column(length = 20)
    private String status;
}
