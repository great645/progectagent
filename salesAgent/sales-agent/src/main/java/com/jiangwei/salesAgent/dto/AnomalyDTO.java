package com.jiangwei.salesAgent.dto;

public record AnomalyDTO(
        //异常类型
        String type,          // 异常类型
        //异常严重程度
        String severity,      // HIGH / MEDIUM / LOW
        //异常主体
        String subject,       // 异常主体（大区名/产品名/销售员名）
        //异常描述
        String description,   // 异常描述
        //处理建议
        String suggestion     // 处理建议
) {}
