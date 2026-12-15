package com.jiangwei.salesAgent.tool;

import com.jiangwei.ragkb.entity.DocChunk;
import com.jiangwei.ragkb.entity.KbDocument;
import com.jiangwei.ragkb.repository.KbDocumentRepository;
import com.jiangwei.ragkb.service.HybridRetrieverService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 企业知识库检索工具：把 RAG 作为 Agent 的一个工具，而不是单独的一条链路。
 * 用于“数据 + 制度/手册/产品文档”的混合问答。
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class KnowledgeSearchTool {

    private final HybridRetrieverService retriever;
    private final KbDocumentRepository documentRepository;

    @Tool(description = """
            检索企业内部知识库，返回可引用的文档片段。适用于：销售手册、退货/售后政策、
            产品参数、渠道政策、制度依据、文档问答。
            回答时必须标注来源文档和章节；如果没有检索到，不要编造。
            """)
    public String searchKnowledge(
            @ToolParam(description = "检索关键词或问题") String query,
            @ToolParam(description = "返回片段数，默认 3，最大 5", required = false) Integer topK,
            ToolContext toolContext) {
        if (query == null || query.isBlank()) {
            return "参数错误：检索关键词不能为空。";
        }
        if (query.length() > 500) {
            query = query.substring(0, 500);
        }
        try {
            Object idsObj = toolContext == null || toolContext.getContext() == null
                    ? null : toolContext.getContext().get("kbIds");
            @SuppressWarnings("unchecked")
            List<Long> kbIds = idsObj instanceof List<?> list
                    ? list.stream().filter(Number.class::isInstance)
                        .map(n -> ((Number) n).longValue()).distinct().toList()
                    : List.of();
            if (kbIds.isEmpty()) {
                return "当前没有可访问的知识库，无法检索文档依据";
            }

            int limit = topK == null ? 3 : Math.max(1, Math.min(topK, 5));
            List<HybridRetrieverService.ScoredChunk> chunks = retriever.retrieve(query, kbIds, limit);
            log.debug("[KnowledgeSearch] kbIds={}, query={}, chunks={}", kbIds, query, chunks.size());
            if (chunks.isEmpty()) {
                return "知识库中没有找到与问题相关的片段，请明确告知用户未检索到依据。";
            }

            StringBuilder sb = new StringBuilder("【知识库检索结果】\n");
            int i = 1;
            for (HybridRetrieverService.ScoredChunk chunk : chunks) {
                DocChunk c = chunk.chunk();
                KbDocument doc = documentRepository.findById(c.getDocId()).orElse(null);
                if (doc == null || Boolean.TRUE.equals(doc.getIsDeleted())
                        || !java.util.Objects.equals(doc.getKbId(), c.getKbId())) {
                    continue;
                }
                String fileName = doc.getFileName();
                sb.append(String.format("[%d] 来源：%s", i++, fileName));
                if (c.getSectionTitle() != null && !c.getSectionTitle().isBlank()) {
                    sb.append(" / ").append(c.getSectionTitle());
                }
                if (c.getPageNum() != null) {
                    sb.append(" / p.").append(c.getPageNum());
                }
                sb.append("\n").append(c.getContent()).append("\n\n");
            }
            if (i == 1) {
                return "知识库中没有找到可引用的有效文档片段，请告知用户未检索到依据。";
            }
            return sb.toString();
        } catch (Exception e) {
            log.warn("searchKnowledge 失败", e);
            return "知识库检索失败，请稍后重试。";
        }
    }
}
