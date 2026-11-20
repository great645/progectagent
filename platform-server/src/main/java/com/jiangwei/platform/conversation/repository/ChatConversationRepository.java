package com.jiangwei.platform.conversation.repository;

import com.jiangwei.platform.conversation.entity.ChatConversation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ChatConversationRepository extends JpaRepository<ChatConversation, UUID> {

    List<ChatConversation> findByUserIdAndIsDeletedFalseOrderByLastActiveAtDesc(Long userId);

    Optional<ChatConversation> findByIdAndUserIdAndIsDeletedFalse(UUID id, Long userId);
}
