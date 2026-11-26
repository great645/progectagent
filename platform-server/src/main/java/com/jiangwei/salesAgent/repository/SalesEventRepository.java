package com.jiangwei.salesAgent.repository;

import com.jiangwei.salesAgent.entity.SalesEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface SalesEventRepository extends JpaRepository<SalesEvent, Long> {

    @Query("SELECT e FROM SalesEvent e " +
           "WHERE e.startDate <= :end AND e.endDate >= :start " +
           "ORDER BY e.startDate")
    List<SalesEvent> findOverlapping(@Param("start") LocalDate start,
                                     @Param("end") LocalDate end);
}
