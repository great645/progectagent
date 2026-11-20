package com.jiangwei.ragkb.controller;

import com.jiangwei.ragkb.dto.ApiResponse;
import com.jiangwei.ragkb.service.FeedbackService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * FeedbackController 单元测试。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("FeedbackController 测试")
class FeedbackControllerTest {

    @Mock
    private FeedbackService feedbackService;

    @InjectMocks
    private FeedbackController feedbackController;

    @Test
    @DisplayName("submitFeedback: 正面反馈调用service")
    void testSubmitFeedback_Positive() {
        ApiResponse<Void> response = feedbackController.submitFeedback(1L, 1, "good");
        assertEquals(200, response.getCode());
        verify(feedbackService, times(1)).submitFeedback(1L, 1, "good");
    }

    @Test
    @DisplayName("submitFeedback: 负面反馈调用service")
    void testSubmitFeedback_Negative() {
        ApiResponse<Void> response = feedbackController.submitFeedback(2L, -1, "不满意");
        assertEquals(200, response.getCode());
        verify(feedbackService).submitFeedback(2L, -1, "不满意");
    }

    @Test
    @DisplayName("submitFeedback: comment为null时也能调用")
    void testSubmitFeedback_NullComment() {
        ApiResponse<Void> response = feedbackController.submitFeedback(3L, 0, null);
        assertEquals(200, response.getCode());
        verify(feedbackService).submitFeedback(3L, 0, null);
    }

    @Test
    @DisplayName("submitFeedback: 返回data为null")
    void testSubmitFeedback_DataIsNull() {
        ApiResponse<Void> response = feedbackController.submitFeedback(4L, 1, "");
        assertNotNull(response);
        assertEquals(null, response.getData());
    }
}
