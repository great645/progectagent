package com.jiangwei.ragkb.service;

import com.jiangwei.ragkb.entity.AnswerFeedback;
import com.jiangwei.ragkb.entity.ChatMessage;
import com.jiangwei.ragkb.repository.AnswerFeedbackRepository;
import com.jiangwei.ragkb.repository.ChatMessageRepository;
import com.jiangwei.ragkb.repository.EvalDatasetRepository;
import com.jiangwei.ragkb.security.UserContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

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
 * FeedbackService 单元测试。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("FeedbackService 测试")
class FeedbackServiceTest {

    @Mock
    private AnswerFeedbackRepository feedbackRepository;
    @Mock
    private ChatMessageRepository messageRepository;
    @Mock
    private EvalDatasetRepository datasetRepository;

    @InjectMocks
    private FeedbackService feedbackService;

    @BeforeEach
    void setUp() {
        UserContext.set(100L, "TECH", "MEMBER");
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("submitFeedback: 消息不存在抛异常")
    void testSubmitFeedback_MessageNotFound() {
        when(messageRepository.findById(99L)).thenReturn(Optional.empty());
        assertThrows(RuntimeException.class,
                () -> feedbackService.submitFeedback(99L, 1, "good"));
        verify(feedbackRepository, never()).save(any(AnswerFeedback.class));
    }

    @Test
    @DisplayName("submitFeedback: 第一次提交正面反馈，新建记录")
    void testSubmitFeedback_FirstPositive() {
        ChatMessage msg = new ChatMessage();
        msg.setId(1L);
        msg.setRole("ASSISTANT");
        when(messageRepository.findById(1L)).thenReturn(Optional.of(msg));
        when(feedbackRepository.findByMessageIdAndUserId(1L, 100L))
                .thenReturn(Optional.empty());

        feedbackService.submitFeedback(1L, 1, null);

        ArgumentCaptor<AnswerFeedback> captor = ArgumentCaptor.forClass(AnswerFeedback.class);
        verify(feedbackRepository).save(captor.capture());
        assertEquals((short) 1, captor.getValue().getFeedback());
        assertEquals(1L, captor.getValue().getMessageId());
        assertEquals(100L, captor.getValue().getUserId());
    }

    @Test
    @DisplayName("submitFeedback: 第一次提交负面反馈，新建记录并写comment")
    void testSubmitFeedback_FirstNegative() {
        ChatMessage msg = new ChatMessage();
        msg.setId(2L);
        when(messageRepository.findById(2L)).thenReturn(Optional.of(msg));
        when(feedbackRepository.findByMessageIdAndUserId(2L, 100L))
                .thenReturn(Optional.empty());

        feedbackService.submitFeedback(2L, -1, "答非所问");

        ArgumentCaptor<AnswerFeedback> captor = ArgumentCaptor.forClass(AnswerFeedback.class);
        verify(feedbackRepository).save(captor.capture());
        assertEquals((short) -1, captor.getValue().getFeedback());
        assertEquals("答非所问", captor.getValue().getComment());
    }

    @Test
    @DisplayName("submitFeedback: 重复提交覆盖原反馈")
    void testSubmitFeedback_Overwrite() {
        ChatMessage msg = new ChatMessage();
        msg.setId(3L);
        AnswerFeedback existing = new AnswerFeedback();
        existing.setId(50L);
        existing.setMessageId(3L);
        existing.setUserId(100L);
        existing.setFeedback((short) 1);
        when(messageRepository.findById(3L)).thenReturn(Optional.of(msg));
        when(feedbackRepository.findByMessageIdAndUserId(3L, 100L))
                .thenReturn(Optional.of(existing));

        feedbackService.submitFeedback(3L, -1, "改变主意");

        assertEquals((short) -1, existing.getFeedback());
        assertEquals("改变主意", existing.getComment());
        verify(feedbackRepository, times(1)).save(existing);
    }

    @Test
    @DisplayName("submitFeedback: 同时更新消息的 feedback 字段")
    void testSubmitFeedback_UpdateMessage() {
        ChatMessage msg = new ChatMessage();
        msg.setId(4L);
        when(messageRepository.findById(4L)).thenReturn(Optional.of(msg));
        when(feedbackRepository.findByMessageIdAndUserId(4L, 100L))
                .thenReturn(Optional.empty());

        feedbackService.submitFeedback(4L, 1, null);

        assertEquals((short) 1, msg.getFeedback());
        verify(messageRepository).save(msg);
    }

    @Test
    @DisplayName("submitFeedback: feedback取值0合法")
    void testSubmitFeedback_Neutral() {
        ChatMessage msg = new ChatMessage();
        msg.setId(5L);
        when(messageRepository.findById(5L)).thenReturn(Optional.of(msg));
        when(feedbackRepository.findByMessageIdAndUserId(5L, 100L))
                .thenReturn(Optional.empty());

        feedbackService.submitFeedback(5L, 0, "中立");

        ArgumentCaptor<AnswerFeedback> captor = ArgumentCaptor.forClass(AnswerFeedback.class);
        verify(feedbackRepository).save(captor.capture());
        assertEquals((short) 0, captor.getValue().getFeedback());
    }

    @Test
    @DisplayName("submitFeedback: 负评时记录日志但不写评估集")
    void testSubmitFeedback_NegativeNoEvalInsert() {
        ChatMessage msg = new ChatMessage();
        msg.setId(6L);
        when(messageRepository.findById(6L)).thenReturn(Optional.of(msg));
        when(feedbackRepository.findByMessageIdAndUserId(6L, 100L))
                .thenReturn(Optional.empty());

        feedbackService.submitFeedback(6L, -1, "不满意");

        verify(datasetRepository, never()).save(any());
    }
}
