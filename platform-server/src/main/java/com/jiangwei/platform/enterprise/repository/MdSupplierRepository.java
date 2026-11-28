package com.jiangwei.platform.enterprise.repository;

import com.jiangwei.platform.enterprise.entity.MdSupplier;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MdSupplierRepository extends JpaRepository<MdSupplier, Long> {
    List<MdSupplier> findAllByOrderByIdAsc();
}
