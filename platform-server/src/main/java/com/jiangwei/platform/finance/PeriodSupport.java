package com.jiangwei.platform.finance;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.regex.Pattern;

/**
 * D9 期间口径：接口默认当前月/当前年，演示种子保留 2026-11/2026 并在当前期无数据时回退标注。
 */
public final class PeriodSupport {

    public static final String DEMO_MONTH = "2026-11";
    public static final int DEMO_YEAR = 2026;
    private static final Pattern MONTH_PATTERN = Pattern.compile("^\\d{4}-(0[1-9]|1[0-2])$");
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    private PeriodSupport() {
    }

    public static String currentMonth() {
        return YearMonth.now(ZONE).toString();
    }

    public static int currentYear() {
        return LocalDate.now(ZONE).getYear();
    }

    public static String requireMonth(String month) {
        if (month == null || !MONTH_PATTERN.matcher(month.trim()).matches()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "月份格式必须为 YYYY-MM");
        }
        return month.trim();
    }

    public static int requireYear(Integer year) {
        if (year == null || year < 2000 || year > 2100) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "年度必须在 2000-2100 之间");
        }
        return year;
    }

    public static String monthEnd(String month) {
        return YearMonth.parse(requireMonth(month)).atEndOfMonth().toString();
    }
}
