package com.jiangwei.salesAgent.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record OrderSummaryDTO(
        //订单号
        String orderNo,
        //销售代表名称
        String repName,
        //客户名称
        String customerName,
        //订单金额
        BigDecimal amount,
        //订单状态
        String status,
        //订单日期
        LocalDate orderDate
) {}
