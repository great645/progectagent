package com.jiangwei.salesAgent.repository;

import com.jiangwei.salesAgent.entity.ChatMemoryEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Repository("salesChatMemoryRepository")
public interface SalesChatMemoryRepository extends JpaRepository<ChatMemoryEntity, Long> {

    Optional<ChatMemoryEntity> findBySessionId(String sessionId);

    @Transactional
    void deleteBySessionId(String sessionId);
}
