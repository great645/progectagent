package com.jiangwei.ragkb.entity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * IndexTask 实体单元测试。
 *
 * 测试范围：
 * 1. 字段默认值
 * 2. 业务方法 canRetry 边界条件
 * 3. 枚举值完整性
 * 4. Lombok @Data 行为
 */
@DisplayName("IndexTask 实体测试")
class IndexTaskTest {

    private IndexTask task;

    @BeforeEach
    void setUp() {
        task = new IndexTask();
    }

    // ==================== 默认值测试 ====================

    @Test
    @DisplayName("新建任务默认状态为PENDING")
    void testNewTaskStatusShouldBePending() {
        assertEquals(IndexTask.TaskStatus.PENDING, task.getStatus());
    }

    @Test
    @DisplayName("新建任务默认类型为INDEX")
    void testNewTaskTypeShouldBeIndex() {
        assertEquals("INDEX", task.getTaskType());
    }

    @Test
    @DisplayName("新建任务默认重试次数为0")
    void testNewTaskRetryCountShouldBeZero() {
        assertEquals(0, task.getRetryCount());
    }

    @Test
    @DisplayName("新建任务默认最大重试次数为3")
    void testNewTaskMaxRetryShouldBeThree() {
        assertEquals(3, task.getMaxRetry());
    }

    @Test
    @DisplayName("新建任务错误信息为null")
    void testNewTaskErrorMsgShouldBeNull() {
        assertEquals(null, task.getErrorMsg());
    }

    // ==================== 业务方法 canRetry 测试 ====================

    @Test
    @DisplayName("canRetry: FAILED状态且未达上限时应返回true")
    void testCanRetry_FailedUnderLimit() {
        task.setStatus(IndexTask.TaskStatus.FAILED);
        task.setRetryCount(1);
        task.setMaxRetry(3);
        assertTrue(task.canRetry());
    }

    @Test
    @DisplayName("canRetry: FAILED状态且达到上限时应返回false")
    void testCanRetry_FailedAtMaxLimit() {
        task.setStatus(IndexTask.TaskStatus.FAILED);
        task.setRetryCount(3);
        task.setMaxRetry(3);
        assertFalse(task.canRetry());
    }

    @Test
    @DisplayName("canRetry: FAILED状态且超过上限时应返回false")
    void testCanRetry_FailedOverLimit() {
        task.setStatus(IndexTask.TaskStatus.FAILED);
        task.setRetryCount(5);
        task.setMaxRetry(3);
        assertFalse(task.canRetry());
    }

    @Test
    @DisplayName("canRetry: DONE状态即使未达上限也应返回false")
    void testCanRetry_DoneState() {
        task.setStatus(IndexTask.TaskStatus.DONE);
        task.setRetryCount(0);
        task.setMaxRetry(3);
        assertFalse(task.canRetry());
    }

    @Test
    @DisplayName("canRetry: PENDING状态即使未达上限也应返回false")
    void testCanRetry_PendingState() {
        task.setStatus(IndexTask.TaskStatus.PENDING);
        task.setRetryCount(0);
        task.setMaxRetry(3);
        assertFalse(task.canRetry());
    }

    @Test
    @DisplayName("canRetry: RUNNING状态即使未达上限也应返回false")
    void testCanRetry_RunningState() {
        task.setStatus(IndexTask.TaskStatus.RUNNING);
        task.setRetryCount(0);
        task.setMaxRetry(3);
        assertFalse(task.canRetry());
    }

    @Test
    @DisplayName("canRetry: 边界值 retryCount=0 maxRetry=1 应能重试")
    void testCanRetry_Boundary_ZeroCount() {
        task.setStatus(IndexTask.TaskStatus.FAILED);
        task.setRetryCount(0);
        task.setMaxRetry(1);
        assertTrue(task.canRetry());
    }

    // ==================== Lombok @Data 行为测试 ====================

    @Test
    @DisplayName("@Data Setter/Getter 正常")
    void testDataSetterGetter() {
        task.setId(100L);
        task.setDocId(1L);
        task.setTaskType("REINDEX");
        task.setErrorMsg("MinIO连接失败");
        task.setStartedAt(LocalDateTime.of(2026, 1, 1, 10, 0));
        task.setFinishedAt(LocalDateTime.of(2026, 1, 1, 10, 5));

        assertEquals(100L, task.getId());
        assertEquals(1L, task.getDocId());
        assertEquals("REINDEX", task.getTaskType());
        assertEquals("MinIO连接失败", task.getErrorMsg());
        assertNotNull(task.getStartedAt());
        assertNotNull(task.getFinishedAt());
    }

    @Test
    @DisplayName("equals/hashCode 由 Lombok @Data 生成")
    void testEqualsAndHashCode() {
        IndexTask t1 = new IndexTask();
        t1.setId(1L);
        t1.setDocId(10L);
        IndexTask t2 = new IndexTask();
        t2.setId(1L);
        t2.setDocId(10L);
        assertEquals(t1, t2);
        assertEquals(t1.hashCode(), t2.hashCode());
    }

    @Test
    @DisplayName("toString 包含关键字段")
    void testToStringContainsFields() {
        task.setId(1L);
        task.setTaskType("INDEX");
        String str = task.toString();
        assertTrue(str.contains("taskType"));
        assertTrue(str.contains("INDEX"));
    }

    // ==================== 枚举值完整性测试 ====================

    @Test
    @DisplayName("TaskStatus 枚举应包含4个值")
    void testTaskStatusEnumValues() {
        IndexTask.TaskStatus[] values = IndexTask.TaskStatus.values();
        assertEquals(4, values.length);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "RUNNING", "DONE", "FAILED"})
    @DisplayName("TaskStatus 枚举值合法性")
    void testTaskStatusValueOf(String name) {
        assertNotNull(IndexTask.TaskStatus.valueOf(name));
    }

    // ==================== 时间戳测试 ====================

    @Test
    @DisplayName("可以正常设置和获取 started_at 和 finished_at")
    void testTimestamps() {
        LocalDateTime start = LocalDateTime.now();
        LocalDateTime end = start.plusMinutes(5);
        task.setStartedAt(start);
        task.setFinishedAt(end);
        assertEquals(start, task.getStartedAt());
        assertEquals(end, task.getFinishedAt());
    }
}
