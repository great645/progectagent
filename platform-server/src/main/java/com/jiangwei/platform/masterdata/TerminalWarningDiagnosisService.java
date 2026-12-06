package com.jiangwei.platform.masterdata;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 终端预警 AI 诊断：把固定规则模板作为证据，交给模型生成分析和决策建议。
 * 模型不允许修改数据，只基于数据库字段做解释。
 */
@Service
public class TerminalWarningDiagnosisService {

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
                       r25, r26, rs, r25max, r26max, trigger, party_id
                FROM public.terminal_warning_record
                ORDER BY CASE level WHEN '高' THEN 1 WHEN '中' THEN 2 ELSE 3 END, id
                """);
    }

    public Map<String, Object> diagnose(Long id) {
        Map<String, Object> row = jdbcTemplate.queryForMap("""
                SELECT * FROM public.terminal_warning_record WHERE id = ?
                """, id);

        String fixedTemplate = String.format(
                "截至%s，%s的%s累计进货数量%s盒，较2025年华康月均进货数量放大%s倍，"
                        + "较2026年华康月均进货数量放大%s倍，并超过2026年历史单月最高点。"
                        + "扫码数据采用%s类订单进行匹配，较2026年扫码月均放大%s倍。"
                        + "建议优先核查上游客户实际销售去向、终端收货真实性，以及是否存在流向集中补报或客户映射异常。",
                "2026-11-09", row.get("terminal"), row.get("product"), row.get("cur_qty"),
                row.get("r25"), row.get("r26"), row.get("scan_type"), row.get("rs"));

        String prompt = """
                你是华康医药终端客户异常预警的诊断 Agent。只能基于下面的数据做分析，不能编造新数字。
                输出必须包含四段：
                1. 诊断结论：这条预警的性质（真实异常/可能补报/映射异常/需核查），并说明置信度。
                2. 数据证据：当月数量、历史月均、倍数、历史最高、扫码倍数，逐项引用。
                3. 风险判断：对渠道、库存、合规或财务的影响。
                4. 处置建议：给销售、供应链、财务/合规各一条可执行动作，并给出优先级。

                预警数据：
                终端：%s
                产品：%s
                风险等级：%s
                当月数量：%s
                2025月均/月份数/最高：%s / %s / %s
                2026月均/月份数/最高：%s / %s / %s
                扫码类型/月均/月份数/当月：%s / %s / %s / %s
                倍数：较2025 %s，较2026 %s，较扫码 %s
                触发指标：%s

                规则模板（可作为表述参考，但必须结合数据判断）：
                %s
                """.formatted(
                row.get("terminal"), row.get("product"), row.get("level"), row.get("cur_qty"),
                row.get("y25_avg"), row.get("y25_n"), row.get("y25_max"),
                row.get("y26_avg"), row.get("y26_n"), row.get("y26_max"),
                row.get("scan_type"), row.get("scan_avg"), row.get("scan_n"), row.get("scan_cur"),
                row.get("r25"), row.get("r26"), row.get("rs"), row.get("trigger"), fixedTemplate);

        String analysis;
        try {
            analysis = String.join("", chatClient.prompt()
                    .system("你是医药流通企业的终端异常预警诊断专家，回答要克制、可执行，禁止编造数据。")
                    .user(prompt)
                    .stream()
                    .content()
                    .collectList()
                    .block(java.time.Duration.ofSeconds(120)));
            if (analysis == null || analysis.isBlank()) throw new IllegalStateException("empty analysis");
        } catch (Exception e) {
            analysis = fallbackAnalysis(row, fixedTemplate);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("terminal", row.get("terminal"));
        result.put("product", row.get("product"));
        result.put("level", row.get("level"));
        result.put("trigger", row.get("trigger"));
        result.put("fixedTemplate", fixedTemplate);
        result.put("analysis", analysis);
        return result;
    }

    private String fallbackAnalysis(Map<String, Object> row, String fixedTemplate) {
        return """
                ### 一、诊断结论
                该预警为高风险异常，需先核查“真实放量”还是“流向集中补报/客户映射异常”，当前置信度中等。

                ### 二、数据证据
                %s

                ### 三、风险判断
                1. 若为真实放量，需关注渠道库存和终端实际消化能力，防止后续退货。
                2. 若为补报或映射异常，可能导致终端覆盖和销量口径失真。
                3. 反向大额退货还会影响回款和合规审计。

                ### 四、处置建议
                - 销售：3 个工作日内核查上游客户实际销售去向和终端收货凭证。
                - 供应链：核对批次、库存和发货记录，判断是否存在集中压货。
                - 财务/合规：暂缓该客户信用扩张，抽查发票、回款和退货链路。

                （AI 服务暂不可用，以上为基于规则和数据的保底诊断。）
                """.formatted(fixedTemplate);
    }
}
