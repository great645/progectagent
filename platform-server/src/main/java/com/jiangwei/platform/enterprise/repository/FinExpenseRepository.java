package com.jiangwei.platform.enterprise.repository;

import com.jiangwei.platform.enterprise.entity.FinExpense;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface FinExpenseRepository extends JpaRepository<FinExpense, Long> {
    List<FinExpense> findAllByOrderByExpenseDateDesc();
}
