package com.jiangwei.salesAgent.dto;

import java.math.BigDecimal;

public record RepSalesDTO(
        //销售代表ID
        Long repId,
        //销售代表名称
        String repName,
        //区域ID
        Long regionId,
        //区域名称
        String regionName,
        //销售金额
        BigDecimal totalAmount,
        //订单数量
        Integer orderCount
) {}

