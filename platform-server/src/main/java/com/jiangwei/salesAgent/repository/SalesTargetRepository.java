package com.jiangwei.salesAgent.repository;

import com.jiangwei.salesAgent.entity.SalesTarget;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;

public interface SalesTargetRepository extends JpaRepository<SalesTarget, Long> {

    List<SalesTarget> findByTargetMonthBetween(LocalDate start, LocalDate end);
}
