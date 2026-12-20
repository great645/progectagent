package com.jiangwei.ragkb.repository;

import com.jiangwei.ragkb.entity.EvalDataset;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EvalDatasetRepository extends JpaRepository<EvalDataset, Long> {

    long countByKbId(Long kbId);

    List<EvalDataset> findByKbId(Long kbId);
}