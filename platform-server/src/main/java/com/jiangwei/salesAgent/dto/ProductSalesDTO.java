package com.jiangwei.salesAgent.dto;

import java.math.BigDecimal;

public record ProductSalesDTO(
        //产品ID
        Long productId,
        //产品SKU编码
        String skuCode,
        //产品名称
        String productName,
        //产品分类
        String category,
        //销售金额
        BigDecimal totalAmount,
        //销售数量
        Integer totalQuantity
) {}
