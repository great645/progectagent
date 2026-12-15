package com.jiangwei.ragkb.service;

import com.jiangwei.ragkb.entity.KnowledgeBase;
import com.jiangwei.ragkb.repository.DocChunkRepository;
import com.jiangwei.ragkb.repository.KbPermissionRepository;
import com.jiangwei.ragkb.repository.KnowledgeBaseRepository;
import com.jiangwei.ragkb.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class HybridRetrieverServiceTest {

    @Mock private EmbeddingService embeddingService;
    @Mock private DocChunkRepository chunkRepository;
    @Mock private TsQueryBuilder tsQueryBuilder;
    @Mock private KnowledgeBaseRepository kbRepository;
    @Mock private KbPermissionRepository permissionRepository;

    private HybridRetrieverService retriever;

    @BeforeEach
    void setUp() {
        retriever = new HybridRetrieverService(embeddingService, chunkRepository,
                tsQueryBuilder, kbRepository, permissionRepository);
        UserContext.set(100L, "TECH", "MEMBER");
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    private KnowledgeBase kb(long id, boolean isPublic, boolean deleted) {
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(id);
        kb.setIsPublic(isPublic);
        kb.setIsDeleted(deleted);
        return kb;
    }

    @Test
    @DisplayName("RAG 权限：只保留公开/授权/未删除 KB，过滤私有越权与已删除 KB")
    void resolveAccessibleKbIdsFiltersByPermissionAndDeletion() {
        when(kbRepository.findById(1L)).thenReturn(Optional.of(kb(1, true, false)));
        when(kbRepository.findById(2L)).thenReturn(Optional.of(kb(2, false, false)));
        when(kbRepository.findById(3L)).thenReturn(Optional.of(kb(3, false, false)));
        when(kbRepository.findById(4L)).thenReturn(Optional.of(kb(4, true, true)));
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(2L, "USER", "100"))
                .thenReturn(true);
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(3L, "USER", "100"))
                .thenReturn(false);
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(3L, "DEPARTMENT", "TECH"))
                .thenReturn(false);

        List<Long> allowed = retriever.resolveAccessibleKbIds(List.of(1L, 2L, 3L, 4L));

        assertEquals(List.of(1L, 2L), allowed);
    }

    @Test
    @DisplayName("RAG 权限：销售角色只能访问公开未删除 KB")
    void salesRoleOnlyPublicKb() {
        UserContext.set(7L, "SLS", "SALES_REP");
        when(kbRepository.findById(1L)).thenReturn(Optional.of(kb(1, true, false)));
        when(kbRepository.findById(2L)).thenReturn(Optional.of(kb(2, false, false)));

        List<Long> allowed = retriever.resolveAccessibleKbIds(List.of(1L, 2L));

        assertEquals(List.of(1L), allowed);
        verifyNoInteractions(permissionRepository);
    }

    @Test
    @DisplayName("无任何可访问 KB 时 retrieveWithPermissionCheck 直接拒绝")
    void retrieveWithPermissionCheckDeniesWhenNoneAllowed() {
        when(kbRepository.findById(99L)).thenReturn(Optional.of(kb(99, false, false)));
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(99L, "USER", "100"))
                .thenReturn(false);
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(99L, "DEPARTMENT", "TECH"))
                .thenReturn(false);

        assertThrows(com.jiangwei.ragkb.exception.BizException.class,
                () -> retriever.retrieveWithPermissionCheck("q", List.of(99L), 5));
        verifyNoInteractions(embeddingService, chunkRepository);
    }

    @Test
    @DisplayName("retrieve 直接调用也会按权限过滤，无权 KB 不触发向量/全文检索")
    void retrieveFiltersBeforeQuerying() {
        when(kbRepository.findById(99L)).thenReturn(Optional.of(kb(99, false, false)));
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(99L, "USER", "100"))
                .thenReturn(false);
        when(permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(99L, "DEPARTMENT", "TECH"))
                .thenReturn(false);

        assertEquals(List.of(), retriever.retrieve("q", List.of(99L), 5));
        verifyNoInteractions(embeddingService, chunkRepository);
    }
}
