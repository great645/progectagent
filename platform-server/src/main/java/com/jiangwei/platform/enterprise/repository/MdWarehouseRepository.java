package com.jiangwei.platform.enterprise.repository;

import com.jiangwei.platform.enterprise.entity.MdWarehouse;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MdWarehouseRepository extends JpaRepository<MdWarehouse, Long> {
    List<MdWarehouse> findAllByOrderByIdAsc();
}
