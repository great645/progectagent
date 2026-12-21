package com.jiangwei.platform.finance;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 按来源单逐笔比较。总额一致仍可能是不同的员工或不同调整。 */
final class PayrollReview {
    private PayrollReview() {}

    record Line(Long sourceId, Long employeeId, String payee, BigDecimal amount) {}

    static void compare(List<Line> preview, List<Map<String, Object>> rows) {
        if (preview == null || preview.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "请重新打开工资明细并逐笔核对");
        }
        Map<Long, Line> seen = new HashMap<>();
        for (Line line : preview) {
            if (line == null || line.sourceId() == null || line.employeeId() == null || line.payee() == null
                    || line.payee().isBlank() || line.amount() == null || seen.put(line.sourceId(), line) != null) {
                throw changed();
            }
        }
        if (seen.size() != rows.size()) throw changed();
        for (Map<String, Object> row : rows) {
            Line line = seen.remove(row.get("adjustment_id"));
            if (line == null || !line.employeeId().equals(row.get("employee_id"))
                    || !line.payee().equals(row.get("employee_name")) || row.get("amount") == null
                    || line.amount().compareTo(new BigDecimal(row.get("amount").toString())) != 0) {
                throw changed();
            }
        }
    }

    static ResponseStatusException changed() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "工资调整来源、人员、期间或金额已变化，请刷新并核对明细");
    }

    static String period(Object value) {
        if (value instanceof java.sql.Date d) value = d.toLocalDate();
        if (value instanceof java.time.LocalDate date) return java.time.YearMonth.from(date).toString();
        return PeriodSupport.requireMonth(value == null ? null : value.toString());
    }

    static String receipt(String reference) {
        if (reference == null || reference.isBlank() || reference.trim().length() > 120
                || reference.chars().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "请填写不超过 120 字的有效回执编号");
        }
        return reference.trim();
    }
}
