package com.jiangwei.platform.enterprise.repository;

import com.jiangwei.platform.enterprise.entity.ScInventory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ScInventoryRepository extends JpaRepository<ScInventory, Long> {
    List<ScInventory> findAllByOrderByExpiryDateAsc();
}
