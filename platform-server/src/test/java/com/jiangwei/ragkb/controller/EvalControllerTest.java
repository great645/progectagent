package com.jiangwei.ragkb.controller;

import com.jiangwei.ragkb.dto.ApiResponse;
import com.jiangwei.ragkb.entity.EvalDataset;
import com.jiangwei.ragkb.repository.DocChunkRepository;
import com.jiangwei.ragkb.repository.EvalDatasetRepository;
import com.jiangwei.ragkb.security.UserContext;
import com.jiangwei.ragkb.service.EvalService;
import com.jiangwei.ragkb.service.PermissionService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * EvalController 单元测试。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("EvalController 测试")
class EvalControllerTest {

    @Mock
    private EvalService evalService;
    @Mock
    private EvalDatasetRepository datasetRepository;
    @Mock
    private DocChunkRepository chunkRepository;
    @Mock
    private PermissionService permissionService;

    @InjectMocks
    private EvalController evalController;

    @BeforeEach
    void setUp() {
        UserContext.set(100L, "TECH", "ADMIN");
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    // ==================== addQuestion 测试 ====================

    @Test
    @DisplayName("addQuestion: 正常新增评估问题")
    void testAddQuestion() {
        EvalController.EvalDatasetRequest req = new EvalController.EvalDatasetRequest();
        req.setQuestion("什么是年假？");
        req.setExpectedAnswer("工作满1年享5天");
        req.setExpectedChunkIds(new Long[]{1L, 2L});

        when(datasetRepository.save(any(EvalDataset.class))).thenAnswer(inv -> {
            EvalDataset e = inv.getArgument(0);
            e.setId(1L);
            return e;
        });

        ApiResponse<EvalDataset> response = evalController.addQuestion(1L, req);

        assertEquals(200, response.getCode());
        ArgumentCaptor<EvalDataset> captor = ArgumentCaptor.forClass(EvalDataset.class);
        verify(datasetRepository).save(captor.capture());
        EvalDataset saved = captor.getValue();
        assertEquals(1L, saved.getKbId());
        assertEquals("什么是年假？", saved.getQuestion());
        assertEquals(100L, saved.getCreatedBy());
    }

    @Test
    @DisplayName("addQuestion: expectedChunkIds可空")
    void testAddQuestion_NullChunkIds() {
        EvalController.EvalDatasetRequest req = new EvalController.EvalDatasetRequest();
        req.setQuestion("q");
        req.setExpectedAnswer("a");
        req.setExpectedChunkIds(null);

        when(datasetRepository.save(any(EvalDataset.class))).thenAnswer(inv -> {
            EvalDataset e = inv.getArgument(0);
            e.setId(2L);
            return e;
        });

        ApiResponse<EvalDataset> response = evalController.addQuestion(1L, req);

        assertEquals(200, response.getCode());
    }

    // ==================== updateQuestion 测试 ====================

    @Test
    @DisplayName("updateQuestion: 正常更新")
    void testUpdateQuestion() {
        EvalDataset existing = new EvalDataset();
        existing.setId(1L);
        existing.setKbId(1L);
        existing.setQuestion("原问题");
        when(datasetRepository.findById(1L)).thenReturn(Optional.of(existing));

        EvalController.EvalDatasetRequest req = new EvalController.EvalDatasetRequest();
        req.setQuestion("新问题");
        req.setExpectedAnswer("新回答");

        evalController.updateQuestion(1L, 1L, req);

        assertEquals("新问题", existing.getQuestion());
        assertEquals("新回答", existing.getExpectedAnswer());
        verify(datasetRepository).save(existing);
    }

    @Test
    @DisplayName("updateQuestion: 评估数据不存在抛异常")
    void testUpdateQuestion_NotFound() {
        when(datasetRepository.findById(99L)).thenReturn(Optional.empty());
        EvalController.EvalDatasetRequest req = new EvalController.EvalDatasetRequest();

        assertThrows(RuntimeException.class, () -> evalController.updateQuestion(1L, 99L, req));
        verify(datasetRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateQuestion: null字段不覆盖")
    void testUpdateQuestion_PartialUpdate() {
        EvalDataset existing = new EvalDataset();
        existing.setId(1L);
        existing.setKbId(1L);
        existing.setQuestion("原问题");
        existing.setExpectedAnswer("原回答");
        when(datasetRepository.findById(1L)).thenReturn(Optional.of(existing));

        EvalController.EvalDatasetRequest req = new EvalController.EvalDatasetRequest();
        req.setQuestion("新问题");
        // expectedAnswer=null
        // expectedChunkIds=null

        evalController.updateQuestion(1L, 1L, req);

        assertEquals("新问题", existing.getQuestion());
        assertEquals("原回答", existing.getExpectedAnswer());
    }

    // ==================== deleteQuestion 测试 ====================

    @Test
    @DisplayName("deleteQuestion: 调用repository.deleteById")
    void testDeleteQuestion() {
        EvalDataset existing = new EvalDataset();
        existing.setId(1L);
        existing.setKbId(1L);
        when(datasetRepository.findById(1L)).thenReturn(Optional.of(existing));
        ApiResponse<Void> response = evalController.deleteQuestion(1L, 1L);
        assertEquals(200, response.getCode());
        verify(datasetRepository, times(1)).deleteById(1L);
    }

    @Test
    @DisplayName("P0 deleteQuestion: 数据集不属于路径 kbId 时拒绝（IDOR 防护）")
    void testDeleteQuestion_CrossKbBlocked() {
        EvalDataset existing = new EvalDataset();
        existing.setId(2L);
        existing.setKbId(999L);
        when(datasetRepository.findById(2L)).thenReturn(Optional.of(existing));

        assertThrows(com.jiangwei.ragkb.exception.BizException.class,
                () -> evalController.deleteQuestion(1L, 2L));
        verify(datasetRepository, never()).deleteById(2L);
    }

    // ==================== listDataset 测试 ====================

    @Test
    @DisplayName("listDataset: 返回该kb下的所有评估问题")
    void testListDataset() {
        EvalDataset e1 = new EvalDataset();
        e1.setId(1L);
        EvalDataset e2 = new EvalDataset();
        e2.setId(2L);
        when(datasetRepository.findByKbId(1L)).thenReturn(List.of(e1, e2));

        ApiResponse<List<EvalDataset>> response = evalController.listDataset(1L);

        assertEquals(2, response.getData().size());
    }

    @Test
    @DisplayName("listDataset: 空列表")
    void testListDataset_Empty() {
        when(datasetRepository.findByKbId(1L)).thenReturn(List.of());

        ApiResponse<List<EvalDataset>> response = evalController.listDataset(1L);

        assertNotNull(response.getData());
        assertEquals(0, response.getData().size());
    }
}
