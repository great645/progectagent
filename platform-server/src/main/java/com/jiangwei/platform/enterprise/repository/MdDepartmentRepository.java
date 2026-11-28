package com.jiangwei.platform.enterprise.repository;

import com.jiangwei.platform.enterprise.entity.MdDepartment;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface MdDepartmentRepository extends JpaRepository<MdDepartment, Long> {
    List<MdDepartment> findAllByOrderByIdAsc();
}
