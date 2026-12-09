package com.jiangwei.platform.masterdata;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 终端预警 AI 说明：把固定规则模板和 Agent 判断合并成一段“预警说明”，
 * 由每日任务生成并落库，诊断页只读取/重新生成这一份说明。
 */
@Service
@Slf4j
public class TerminalWarningDiagnosisService {

    private static final DecimalFormat INT = new DecimalFormat("#,##0");
    private static final DecimalFormat ONE_DECIMAL = new DecimalFormat("0.#");

    private final JdbcTemplate jdbcTemplate;
    private final ChatClient chatClient;

    public TerminalWarningDiagnosisService(JdbcTemplate jdbcTemplate, ChatModel chatModel) {
        this.jdbcTemplate = jdbcTemplate;
        this.chatClient = ChatClient.builder(chatModel).build();
    }

    public List<Map<String, Object>> records() {
        return jdbcTemplate.queryForList("""
                SELECT id, batch_ym, level, terminal, product, cur_qty, upstreams,
                       y25_avg, y25_n, y25_max, y26_avg, y26_n, y26_max,
                       scan_type, scan_avg, scan_n, scan_cur,
                       r25, r26, rs, r25max, r26max, trigger, party_id,
                       ai_description, ai_generated_at
                FROM public.terminal_warning_record
                ORDER BY CASE level WHEN '高' THEN 1 WHEN '中' THEN 2 ELSE 3 END, id
                """);
    }

    public Map<String, Object> diagnose(Long id) {
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT * FROM public.terminal_warning_record WHERE id = ?", id);
        String fixedTemplate = buildFixedTemplate(row);
        String description = generateDescription(row, fixedTemplate);
        jdbcTemplate.update("""
                UPDATE public.terminal_warning_record
                SET ai_description = ?, ai_generated_at = now()
                WHERE id = ?
                """, description, id);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("terminal", row.get("terminal"));
        result.put("product", row.get("product"));
        result.put("level", row.get("level"));
        result.put("trigger", row.get("trigger"));
        result.put("fixedTemplate", fixedTemplate);
        result.put("description", description);
        result.put("analysis", description);
        return result;
    }

    /**
     * 每日自动任务入口：为最新批次中还没有 AI 说明的记录生成说明。
     * 逐条生成，失败不影响其他记录，返回成功数量。
     */
    public int generateDailyDescriptions() {
        List<Long> ids = jdbcTemplate.queryForList("""
                SELECT id FROM public.terminal_warning_record
                WHERE batch_ym = (SELECT max(batch_ym) FROM public.terminal_warning_record)
                  AND (ai_generated_at IS NULL OR CAST(ai_generated_at AS DATE) < CURRENT_DATE)
                ORDER BY id
                """, Long.class);
        int ok = 0;
        for (Long id : ids) {
            try {
                diagnose(id);
                ok++;
            } catch (Exception e) {
                log.warn("生成终端预警说明失败: id={}", id, e);
            }
        }
        return ok;
    }

    private String buildFixedTemplate(Map<String, Object> row) {
        String scanType = row.get("scan_type") == null ? "销售出库" : String.valueOf(row.get("scan_type"));
        String highPoint = "";
        try {
            BigDecimal cur = new BigDecimal(String.valueOf(row.get("cur_qty")));
            if (row.get("y26_max") != null && cur.compareTo(new BigDecimal(String.valueOf(row.get("y26_max")))) > 0) {
                highPoint = "，并超过2026年历史单月最高点";
            } else {
                highPoint = "，未超过2026年历史单月最高点";
            }
        } catch (Exception ignored) {
            highPoint = "，未超过2026年历史单月最高点";
        }
        return "截至2026年11月9日，" + row.get("terminal") + "的" + row.get("product")
                + "累计进货数量" + fmtInt(row.get("cur_qty")) + "盒，"
                + ratioText("较2025年中华人康月均进货数量", row.get("r25")) + "，"
                + ratioText("较2026年中华人康月均进货数量", row.get("r26"))
                + highPoint + "。"
                + "扫码数据采用" + scanType + "类订单进行匹配，"
                + scanRatioText(row.get("rs")) + "。"
                + "建议优先核查上游客户实际销售去向、终端收货真实性，以及是否存在流向集中补报或客户映射异常。";
    }

    private String ratioText(String label, Object ratio) {
        if (ratio == null) return label + "无有效数据，无法计算对应倍数";
        BigDecimal r = new BigDecimal(String.valueOf(ratio));
        if (r.signum() < 0) return label + "倍数为负（历史基准净额为负），按≥20倍处理";
        return label + "放大" + fmtNum(ratio) + "倍";
    }

    private String scanRatioText(Object ratio) {
        if (ratio == null) return "扫码月均无法计算";
        BigDecimal r = new BigDecimal(String.valueOf(ratio));
        if (r.signum() < 0) return "较2026年扫码月均倍数为负";
        return "较2026年扫码月均放大" + fmtNum(ratio) + "倍";
    }

    private String generateDescription(Map<String, Object> row, String fixedTemplate) {
        String prompt = """
                你是中华人康医药的终端异常预警分析 Agent。请把“固定规则说明”作为预警说明的开头事实，
                再基于下面的预警字段补充你的判断和决策，最终合并成**一段连续的预警说明**。
                要求：
                1. 不要输出 Markdown 标题，不要分“固定模板/AI 分析”两块，直接写成一段完整说明；
                2. 第一句保留固定说明中的事实，不得修改任何数字；
                3. 接着写“判断：……”，说明是真实放量、集中补报、客户映射异常还是需核查，并给出置信度；
                4. 再写“证据：……”，引用当月数量、历史月均、倍数、历史最高、扫码倍数；
                5. 最后写“处置：……”，分别给销售、供应链、财务/合规各一条可执行动作；
                6. 总长度 200~350 字，语气克制，不编造数据。

                固定规则说明：
                %s

                预警字段：
                终端：%s
                产品：%s
                风险等级：%s
                当月数量：%s
                2025月均/月份数/最高：%s / %s / %s
                2026月均/月份数/最高：%s / %s / %s
                扫码类型/月均/月份数/当月：%s / %s / %s / %s
                倍数：较2025 %s，较2026 %s，较扫码 %s
                触发指标：%s
                """.formatted(
                fixedTemplate,
                row.get("terminal"), row.get("product"), row.get("level"), fmtInt(row.get("cur_qty")),
                fmtInt(row.get("y25_avg")), row.get("y25_n"), fmtInt(row.get("y25_max")),
                fmtInt(row.get("y26_avg")), row.get("y26_n"), fmtInt(row.get("y26_max")),
                row.get("scan_type"), fmtInt(row.get("scan_avg")), row.get("scan_n"), fmtInt(row.get("scan_cur")),
                fmtNum(row.get("r25")), fmtNum(row.get("r26")), fmtNum(row.get("rs")),
                row.get("trigger"));

        try {
            String result = String.join("", chatClient.prompt()
                    .system("你是医药流通企业的终端异常预警分析专家。只基于给定数据写预警说明，禁止编造。")
                    .user(prompt)
                    .stream()
                    .content()
                    .collectList()
                    .block(Duration.ofSeconds(120)));
            if (result != null && !result.isBlank()) {
                return result.strip();
            }
        } catch (Exception e) {
            log.warn("AI 终端预警说明生成失败，使用保底说明", e);
        }
        return fallbackDescription(row, fixedTemplate);
    }

    private String fallbackDescription(Map<String, Object> row, String fixedTemplate) {
        return fixedTemplate + " 判断：该预警需优先核查，当前对“真实放量”与“集中补报/客户映射异常”的置信度均为中等。"
                + "证据：当月数量明显高于历史月均，且扫码当月为0，扫码链路暂时无法验证真实销售去向。"
                + "处置：销售在3个工作日内核查上游客户实际销售去向和终端收货凭证；"
                + "供应链核对批次、库存和发货记录，判断是否存在集中压货；"
                + "财务/合规暂缓该客户信用扩张，抽查发票、回款和退货链路。";
    }

    private String fmtInt(Object value) {
        if (value == null) return "—";
        return INT.format(new BigDecimal(String.valueOf(value)));
    }

    private String fmtNum(Object value) {
        if (value == null) return "—";
        return ONE_DECIMAL.format(new BigDecimal(String.valueOf(value)).setScale(1, RoundingMode.HALF_UP));
    }
}
