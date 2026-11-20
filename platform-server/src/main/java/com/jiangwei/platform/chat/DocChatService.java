package com.jiangwei.platform.chat;

import com.jiangwei.ragkb.dto.RagResponse;
import com.jiangwei.ragkb.service.ConfidenceFilter;
import com.jiangwei.ragkb.service.ContextTrimmerService;
import com.jiangwei.ragkb.service.EnhancedRetrieverService;
import com.jiangwei.ragkb.service.HybridRetrieverService;
import com.jiangwei.ragkb.service.RagPromptTemplate;
import com.jiangwei.ragkb.service.RerankerService;
import com.jiangwei.ragkb.service.SourceBuilder;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;

import java.util.List;

/**
 * 文档问答：复用原 rag-kb 的检索/精排/过滤/裁剪链路，只把生成部分接到统一 SSE。
 */
@Service
public class DocChatService {

    private static final String NOT_FOUND_MESSAGE =
            "在知识库中未找到与该问题相关的内容。请尝试用不同关键词提问，或联系相关部门。";

    private final EnhancedRetrieverService retriever;
    private final RerankerService reranker;
    private final ConfidenceFilter confidenceFilter;
    private final ContextTrimmerService contextTrimmer;
    private final SourceBuilder sourceBuilder;
    private final ChatClient chatClient;

    public DocChatService(EnhancedRetrieverService retriever,
                          RerankerService reranker,
                          ConfidenceFilter confidenceFilter,
                          ContextTrimmerService contextTrimmer,
                          SourceBuilder sourceBuilder,
                          @Qualifier("chatClient") ChatClient chatClient) {
        this.retriever = retriever;
        this.reranker = reranker;
        this.confidenceFilter = confidenceFilter;
        this.contextTrimmer = contextTrimmer;
        this.sourceBuilder = sourceBuilder;
        this.chatClient = chatClient;
    }

    public Prepared prepare(String question, List<Long> kbIds) {
        List<Long> kbList = kbIds == null ? List.of() : kbIds;
        var candidates = retriever.retrieveWithHyde(question, kbList, 20);
        var reranked = reranker.rerank(question, candidates, 5);
        var filtered = confidenceFilter.filter(reranked);
        if (filtered.isEmpty()) {
            return new Prepared(Flux.just(NOT_FOUND_MESSAGE), List.of());
        }
        var trimmed = contextTrimmer.trim(filtered);
        String systemPrompt = RagPromptTemplate.buildSystemPrompt(buildContext(trimmed), trimmed.size());
        Flux<String> tokens = chatClient.prompt()
                .system(systemPrompt)
                .user(question)
                .stream()
                .content();
        return new Prepared(tokens, trimmed);
    }

    public List<RagResponse.Source> sources(String answer, List<HybridRetrieverService.ScoredChunk> chunks) {
        if (chunks == null || chunks.isEmpty()) {
            return List.of();
        }
        return sourceBuilder.buildSources(answer, chunks);
    }

    private String buildContext(List<HybridRetrieverService.ScoredChunk> chunks) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < chunks.size(); i++) {
            var sc = chunks.get(i);
            sb.append("[参考").append(i + 1).append("]");
            if (sc.chunk().getSectionTitle() != null) {
                sb.append(" ").append(sc.chunk().getSectionTitle());
            }
            sb.append("\n").append(sc.content()).append("\n\n");
        }
        return sb.toString().strip();
    }

    public record Prepared(Flux<String> tokens, List<HybridRetrieverService.ScoredChunk> chunks) {
    }
}
