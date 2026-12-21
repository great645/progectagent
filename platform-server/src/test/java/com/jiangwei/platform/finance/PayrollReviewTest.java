package com.jiangwei.platform.finance;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class PayrollReviewTest {
    private final List<Map<String, Object>> rows = List.of(
            Map.of("adjustment_id", 5L, "employee_id", 3L, "employee_name", "甲", "amount", new BigDecimal("100.00")),
            Map.of("adjustment_id", 6L, "employee_id", 4L, "employee_name", "乙", "amount", -5));
    private final PayrollReview.Line first = new PayrollReview.Line(5L, 3L, "甲", new BigDecimal("100"));
    private final PayrollReview.Line second = new PayrollReview.Line(6L, 4L, "乙", new BigDecimal("-5.00"));

    @Test void reviewUsesSourceAndPayeeNotOrder() {
        PayrollReview.compare(List.of(second, first), rows);
        for (var changed : List.of(first, new PayrollReview.Line(6L, 3L, "甲", BigDecimal.valueOf(-5)),
                new PayrollReview.Line(6L, 4L, "乙", BigDecimal.valueOf(5)))) {
            assertThrows(ResponseStatusException.class, () -> PayrollReview.compare(List.of(first, changed), rows));
        }
    }

    @Test void scheduleUsesStoredMonthWithoutFallback() {
        assertEquals("2025-04", PayrollReview.period(java.sql.Date.valueOf("2025-04-01")));
        assertEquals("2025-04", PayrollReview.period(java.time.LocalDate.of(2025,4,1)));
        assertThrows(ResponseStatusException.class, () -> PayrollReview.period(null));
        assertThrows(ResponseStatusException.class, () -> PayrollReview.period("2025-13"));
    }

    @Test void requiresReviewAndReference() {
        assertThrows(ResponseStatusException.class, () -> PayrollReview.compare(null, rows));
        assertThrows(ResponseStatusException.class, () -> PayrollReview.receipt("   "));
        assertThrows(ResponseStatusException.class, () -> PayrollReview.receipt("a\nb"));
        assertEquals("QA-7", PayrollReview.receipt(" QA-7 "));
    }
}
