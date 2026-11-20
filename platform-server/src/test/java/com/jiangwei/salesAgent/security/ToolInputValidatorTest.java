package com.jiangwei.salesAgent.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ToolInputValidator 工具入参校验器单元测试。
 *
 * 测试范围：
 * 1. validateDate 日期格式校验
 * 2. validateRegionName 大区名称白名单
 * 3. validateChartType 图表类型白名单
 * 4. validateDimension 维度白名单
 * 5. validateTopN 取值范围裁剪
 */
@DisplayName("ToolInputValidator 测试")
class ToolInputValidatorTest {

    private final ToolInputValidator validator = new ToolInputValidator();

    // ==================== validateDate ====================

    @Test
    @DisplayName("validateDate: 合法日期原样返回")
    void testValidateDate_Valid() {
        assertEquals("2026-01-15", validator.validateDate("2026-01-15"));
        assertEquals("2025-12-31", validator.validateDate("2025-12-31"));
    }

    @Test
    @DisplayName("validateDate: null 抛 IllegalArgumentException")
    void testValidateDate_Null() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> validator.validateDate(null));
        assertTrue(ex.getMessage().contains("日期格式"));
    }

    @Test
    @DisplayName("validateDate: 错误格式抛 IllegalArgumentException")
    void testValidateDate_WrongFormat() {
        assertThrows(IllegalArgumentException.class,
                () -> validator.validateDate("2026/01/15"));
        assertThrows(IllegalArgumentException.class,
                () -> validator.validateDate("26-01-15"));
        assertThrows(IllegalArgumentException.class,
                () -> validator.validateDate("2026-1-15"));
        assertThrows(IllegalArgumentException.class,
                () -> validator.validateDate(""));
    }

    @Test
    @DisplayName("validateDate: 形如 2026-13-01 这种月份不合法抛异常")
    void testValidateDate_InvalidMonth() {
        assertThrows(IllegalArgumentException.class,
                () -> validator.validateDate("2026-13-01"));
    }

    // ==================== validateRegionName ====================

    @Test
    @DisplayName("validateRegionName: 四个大区均合法")
    void testValidateRegionName_Valid() {
        assertEquals("华东区", validator.validateRegionName("华东区"));
        assertEquals("华南区", validator.validateRegionName("华南区"));
        assertEquals("华北区", validator.validateRegionName("华北区"));
        assertEquals("西南区", validator.validateRegionName("西南区"));
    }

    @Test
    @DisplayName("validateRegionName: null 或空 返回 null（不抛异常）")
    void testValidateRegionName_NullOrEmpty() {
        assertNull(validator.validateRegionName(null));
        assertNull(validator.validateRegionName(""));
        assertNull(validator.validateRegionName("   "));
    }

    @Test
    @DisplayName("validateRegionName: 非法大区抛 IllegalArgumentException")
    void testValidateRegionName_Invalid() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> validator.validateRegionName("西北区"));
        assertTrue(ex.getMessage().contains("无效的大区名称"));
    }

    // ==================== validateChartType ====================

    @Test
    @DisplayName("validateChartType: line/bar/pie 均合法")
    void testValidateChartType_Valid() {
        assertEquals("line", validator.validateChartType("line"));
        assertEquals("bar", validator.validateChartType("bar"));
        assertEquals("pie", validator.validateChartType("pie"));
    }

    @Test
    @DisplayName("validateChartType: 非法类型抛 IllegalArgumentException")
    void testValidateChartType_Invalid() {
        assertThrows(IllegalArgumentException.class,
                () -> validator.validateChartType("scatter"));
        assertThrows(IllegalArgumentException.class,
                () -> validator.validateChartType(""));
        assertThrows(IllegalArgumentException.class,
                () -> validator.validateChartType(null));
    }

    // ==================== validateDimension ====================

    @Test
    @DisplayName("validateDimension: region/rep/category 均合法")
    void testValidateDimension_Valid() {
        assertEquals("region", validator.validateDimension("region"));
        assertEquals("rep", validator.validateDimension("rep"));
        assertEquals("category", validator.validateDimension("category"));
    }

    @Test
    @DisplayName("validateDimension: 非法维度抛 IllegalArgumentException")
    void testValidateDimension_Invalid() {
        assertThrows(IllegalArgumentException.class,
                () -> validator.validateDimension("product"));
        assertThrows(IllegalArgumentException.class,
                () -> validator.validateDimension(null));
    }

    // ==================== validateTopN ====================

    @Test
    @DisplayName("validateTopN: 正常值原样返回")
    void testValidateTopN_Normal() {
        assertEquals(5, validator.validateTopN(5));
        assertEquals(10, validator.validateTopN(10));
    }

    @Test
    @DisplayName("validateTopN: 0 或负数裁剪为 1")
    void testValidateTopN_TooSmall() {
        assertEquals(1, validator.validateTopN(0));
        assertEquals(1, validator.validateTopN(-10));
    }

    @Test
    @DisplayName("validateTopN: 超过 20 裁剪为 20")
    void testValidateTopN_TooLarge() {
        assertEquals(20, validator.validateTopN(21));
        assertEquals(20, validator.validateTopN(1000));
    }

    @Test
    @DisplayName("validateTopN: 边界值 1 和 20 不变")
    void testValidateTopN_Boundary() {
        assertEquals(1, validator.validateTopN(1));
        assertEquals(20, validator.validateTopN(20));
    }
}
