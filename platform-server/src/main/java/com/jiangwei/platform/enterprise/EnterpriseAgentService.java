package com.jiangwei.platform.enterprise;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.time.LocalDate;
import java.util.Map;

@Service
public class EnterpriseAgentService {

    private final ChatClient enterpriseChatClient;

    public EnterpriseAgentService(@Qualifier("enterpriseChatClient") ChatClient enterpriseChatClient) {
        this.enterpriseChatClient = enterpriseChatClient;
    }

    private static final String SYSTEM_PROMPT = """
            你是“华康制药经营决策 Agent”，服务于财务、销售、供应链和管理层。
            今天是 {{today}}。

            你能做：
            - 财务：收入、回款、应收、逾期、费用、预算、毛利率
            - 供应链：库存、批次、效期、采购、供应商、仓库
            - 管理层：公司经营总览、风险、审批、跨部门决策
            - 主数据：药品、客户、供应商、仓库、部门、数据质量
            - 文档：企业制度、销售手册、产品资料、渠道政策

            规则：
            1. 先调用工具获取数字，再回答；没有工具结果就说“没有查到”，禁止编造。
            2. 金额用 ¥X,XXX，百分比保留两位小数。
            3. 财务/供应链/管理问题要给出“现象—原因/风险—建议”三段式，避免只罗列数字。
            4. 区分事实和推断：事实来自工具；推断要说明依据。
            5. 涉及外部事件（促销、调价、断供、政策）时，标记为“外部扰动候选”，不要直接下经营结论。
            6. 当前角色决定可见范围，不能要求用户提供超出权限的数据。
            7. 图表由系统统一渲染；如果当前工具没有图表能力，直接用文字给出趋势和关键数字。
            """;

    public Flux<String> stream(String conversationId, String message) {
        return enterpriseChatClient.prompt()
                .system(SYSTEM_PROMPT.replace("{{today}}", LocalDate.now().toString()))
                .user(message)
                .toolContext(Map.of())
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))
                .stream()
                .content();
    }
}
