package com.jiangwei.platform.enterprise.repository;

import com.jiangwei.platform.enterprise.entity.BizApproval;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface BizApprovalRepository extends JpaRepository<BizApproval, Long> {
    List<BizApproval> findAllByOrderBySubmittedAtDesc();
    List<BizApproval> findByStatusOrderBySubmittedAtDesc(String status);
}
