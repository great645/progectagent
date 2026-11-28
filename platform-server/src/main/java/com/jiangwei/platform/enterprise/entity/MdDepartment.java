package com.jiangwei.platform.enterprise.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "md_department", schema = "public")
@Getter
@Setter
@NoArgsConstructor
public class MdDepartment {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true, length = 20)
    private String code;
    @Column(nullable = false, length = 80)
    private String name;
    @Column(nullable = false, length = 30)
    private String type;
    @Column(length = 50)
    private String manager;
    @Column(name = "cost_center", length = 30)
    private String costCenter;
    private Integer headcount;
}
