package com.jiangwei.salesAgent.dto;

import java.math.BigDecimal;

public record RegionSalesDTO(
        //区域ID
        Long regionId,
        //区域名称
        String regionName,
        //销售金额
        BigDecimal totalAmount,
        //订单数量
        Integer orderCount,
        //利润
        BigDecimal totalProfit
) {}
