package com.jiangwei.salesAgent.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;

@Entity
@Table(name = "sales_event", schema = "sales")
@Getter
@Setter
@NoArgsConstructor
public class SalesEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String title;

    @Column(name = "event_type", nullable = false, length = 30)
    private String eventType;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "region_id")
    private Long regionId;

    @Column(name = "product_category", length = 50)
    private String productCategory;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "end_date", nullable = false)
    private LocalDate endDate;
}
