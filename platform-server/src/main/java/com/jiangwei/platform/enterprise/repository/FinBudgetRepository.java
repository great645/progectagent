package com.jiangwei.platform.enterprise.repository;

import com.jiangwei.platform.enterprise.entity.FinBudget;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;

public interface FinBudgetRepository extends JpaRepository<FinBudget, Long> {
    List<FinBudget> findByPeriodMonthOrderByDepartmentCodeAsc(LocalDate periodMonth);
}
