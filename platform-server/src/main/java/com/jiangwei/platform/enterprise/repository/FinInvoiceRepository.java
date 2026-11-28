package com.jiangwei.platform.enterprise.repository;

import com.jiangwei.platform.enterprise.entity.FinInvoice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface FinInvoiceRepository extends JpaRepository<FinInvoice, Long> {
    List<FinInvoice> findAllByOrderByIssueDateDesc();
}
