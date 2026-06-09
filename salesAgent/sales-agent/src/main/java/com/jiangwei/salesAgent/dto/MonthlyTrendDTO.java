package com.jiangwei.salesAgent.dto;

import java.math.BigDecimal;

public record MonthlyTrendDTO(
        //月份
        String month,           // 格式：2026-4
        // 销售金额
        BigDecimal totalAmount,
        // 订单数量
        Integer orderCount
) {}
