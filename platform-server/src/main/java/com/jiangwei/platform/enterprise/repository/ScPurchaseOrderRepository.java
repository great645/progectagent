package com.jiangwei.platform.enterprise.repository;

import com.jiangwei.platform.enterprise.entity.ScPurchaseOrder;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ScPurchaseOrderRepository extends JpaRepository<ScPurchaseOrder, Long> {
    List<ScPurchaseOrder> findAllByOrderByOrderDateDesc();
}
