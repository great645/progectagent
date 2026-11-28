package com.jiangwei.platform.enterprise.repository;

import com.jiangwei.platform.enterprise.entity.MdCustomer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MdCustomerRepository extends JpaRepository<MdCustomer, Long> {
    List<MdCustomer> findAllByOrderByIdAsc();
}
