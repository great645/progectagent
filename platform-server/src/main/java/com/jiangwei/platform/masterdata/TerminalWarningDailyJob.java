package com.jiangwei.platform.masterdata;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 每天 08:10 在预警数据跑完后，自动为缺少预警说明的记录生成 AI 描述。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class TerminalWarningDailyJob {

    private final TerminalWarningDiagnosisService diagnosisService;

    @Scheduled(cron = "0 10 8 * * ?")
    public void generateDailyDescriptions() {
        int count = diagnosisService.generateDailyDescriptions();
        log.info("终端预警 AI 说明每日生成完成，成功 {} 条", count);
    }
}
