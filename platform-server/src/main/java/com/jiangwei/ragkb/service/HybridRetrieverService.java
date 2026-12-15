package com.jiangwei.ragkb.service;

import com.jiangwei.ragkb.entity.DocChunk;
import com.jiangwei.ragkb.repository.DocChunkRepository;
import com.jiangwei.ragkb.repository.KbPermissionRepository;
import com.jiangwei.ragkb.repository.KnowledgeBaseRepository;
import com.jiangwei.ragkb.security.UserContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class HybridRetrieverService {

    private final EmbeddingService embeddingService;
    private final DocChunkRepository chunkRepository;
    private final TsQueryBuilder tsQueryBuilder;
    private final KnowledgeBaseRepository kbRepository;
    private final KbPermissionRepository permissionRepository;

    @Value("${rag.retrieval.vector-top-k:20}")
    private int vectorTopK;

    @Value("${rag.retrieval.fulltext-top-k:20}")
    private int fulltextTopK;

    /** RRF 平滑参数，通常取 60 */
    private static final int RRF_K = 60;

    /**
     * 混合检索：向量检索 + 全文检索，RRF 融合排序。
     *
     * @param question 用户问题（原始，未向量化）
     * @param kbIds    要查询的知识库 ID 列表
     * @param topN     最终返回的 chunk 数量（RRF 排序后取 TopN）
     * @return 按 RRF 分数排序的 chunk 列表（含分数信息）
     */
    public List<ScoredChunk> retrieve(String question, List<Long> kbIds, int topN) {
        List<Long> allowedKbIds = resolveAccessibleKbIds(kbIds);
        if (allowedKbIds.isEmpty()) {
            log.warn("[HybridRetriever] 无可访问知识库，拒绝检索：userId={}，requested={}",
                    UserContext.getUserId(), kbIds);
            return List.of();
        }
        return retrieveAllowed(question, allowedKbIds, topN);
    }

    private List<ScoredChunk> retrieveAllowed(String question, List<Long> kbIds, int topN) {
        // Step 1：向量检索
        float[] queryEmbedding = embeddingService.embed(question);
        String embeddingStr = toVectorString(queryEmbedding);

        List<List<DocChunk>> perKbVector = kbIds.stream()
                .map(kbId -> chunkRepository.findByVectorSimilarity(kbId, embeddingStr, vectorTopK))
                .toList();
        List<DocChunk> vectorResults = interleave(perKbVector);

        // Step 2：全文检索
        String tsQuery = tsQueryBuilder.build(question);
        List<List<DocChunk>> perKbFulltext = new ArrayList<>();
        if (tsQuery != null) {
            perKbFulltext = kbIds.stream()
                    .map(kbId -> chunkRepository.findByFullTextSearch(kbId, tsQuery, fulltextTopK))
                    .toList();
        }
        List<DocChunk> fulltextResults = interleave(perKbFulltext);

        log.debug("[HybridRetriever] 向量检索召回={}，全文检索召回={}",
                vectorResults.size(), fulltextResults.size());

        // Step 3：RRF 融合
        List<ScoredChunk> merged = rrfMerge(vectorResults, fulltextResults);

        // Step 4：取 TopN
        List<ScoredChunk> topResults = merged.stream()
                .limit(topN)
                .collect(Collectors.toList());

        log.info("[HybridRetriever] RRF 融合后 TopN={}，返回 {} 条", topN, topResults.size());
        return topResults;
    }

    /**
     * 权限安全的混合检索——在调用前过滤 kbIds。
     * 用户传入 kbIds，只有实际有权限的才会被检索。
     */
    public List<ScoredChunk> retrieveWithPermissionCheck(
            String question, List<Long> requestedKbIds, int topN) {

        List<Long> allowedKbIds = resolveAccessibleKbIds(requestedKbIds);

        if (allowedKbIds.isEmpty()) {
            throw com.jiangwei.ragkb.exception.BizException.forbidden("您对所请求的知识库没有访问权限");
        }

        List<Long> requested = requestedKbIds == null ? List.of() : requestedKbIds.stream()
                .filter(java.util.Objects::nonNull).distinct().toList();
        if (allowedKbIds.size() < requested.size()) {
            List<Long> denied = requested.stream()
                    .filter(id -> !allowedKbIds.contains(id))
                    .toList();
            log.warn("[权限过滤] userId={} 无权访问 kbIds={}，已过滤",
                    UserContext.getUserId(), denied);
        }

        return retrieveAllowed(question, allowedKbIds, topN);
    }

    /**
     * 统一的可访问知识库解析：过滤不存在的、已删除的、无权限的 KB。
     * 管理员可访问全部未删除 KB；销售角色只能访问公开未删除 KB；其他角色按公开/用户/部门授权。
     */
    public List<Long> resolveAccessibleKbIds(List<Long> requestedKbIds) {
        if (requestedKbIds == null || requestedKbIds.isEmpty()) {
            return List.of();
        }
        List<Long> distinct = requestedKbIds.stream()
                .filter(java.util.Objects::nonNull)
                .distinct()
                .toList();
        if (UserContext.isAdmin()) {
            return distinct.stream()
                    .filter(id -> kbRepository.findById(id)
                            .map(kb -> !Boolean.TRUE.equals(kb.getIsDeleted()))
                            .orElse(false))
                    .toList();
        }
        String role = UserContext.getRole();
        boolean salesRole = role != null && role.startsWith("SALES_");
        String userId = String.valueOf(UserContext.getUserId());
        String deptId = UserContext.getDepartmentId();

        return distinct.stream()
                .filter(kbId -> {
                    var kbOpt = kbRepository.findById(kbId);
                    if (kbOpt.isEmpty() || Boolean.TRUE.equals(kbOpt.get().getIsDeleted())) {
                        return false;
                    }
                    boolean isPublic = Boolean.TRUE.equals(kbOpt.get().getIsPublic());
                    if (isPublic) return true;
                    if (salesRole) return false;

                    return permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(
                            kbId, "USER", userId)
                            || permissionRepository.existsByKbIdAndSubjectTypeAndSubjectId(
                            kbId, "DEPARTMENT", deptId);
                })
                .toList();
    }

    /**
     * 多知识库结果不能直接 flatMap 后做 RRF：第一个库的所有 chunk 会占满前排。
     * 这里按“每个库的第 1 名、每个库的第 2 名……”交错合并，保证各库都有公平的初始排名。
     */
    private List<DocChunk> interleave(List<List<DocChunk>> lists) {
        if (lists == null || lists.isEmpty()) return List.of();
        int maxSize = lists.stream().mapToInt(List::size).max().orElse(0);
        List<DocChunk> merged = new ArrayList<>();
        for (int rank = 0; rank < maxSize; rank++) {
            for (List<DocChunk> list : lists) {
                if (rank < list.size()) merged.add(list.get(rank));
            }
        }
        return merged;
    }

    /**
     * RRF 融合两路结果。
     * 去重：同一个 chunk 出现在两路结果中时，分数累加。
     */
    private List<ScoredChunk> rrfMerge(List<DocChunk> vectorList, List<DocChunk> fulltextList) {
        // key: chunkId → RRF 分数
        Map<Long, Double> scoreMap = new LinkedHashMap<>();
        Map<Long, DocChunk> chunkMap = new HashMap<>();

        // 向量检索结果计分
        for (int rank = 0; rank < vectorList.size(); rank++) {
            DocChunk chunk = vectorList.get(rank);
            double rrfScore = 1.0 / (RRF_K + rank + 1);
            scoreMap.merge(chunk.getId(), rrfScore, Double::sum);
            chunkMap.put(chunk.getId(), chunk);
        }

        // 全文检索结果计分（累加）
        for (int rank = 0; rank < fulltextList.size(); rank++) {
            DocChunk chunk = fulltextList.get(rank);
            double rrfScore = 1.0 / (RRF_K + rank + 1);
            scoreMap.merge(chunk.getId(), rrfScore, Double::sum);
            chunkMap.put(chunk.getId(), chunk);
        }

        // 按 RRF 分数降序排列
        return scoreMap.entrySet().stream()
                .sorted(Map.Entry.<Long, Double>comparingByValue().reversed())
                .map(e -> new ScoredChunk(chunkMap.get(e.getKey()), e.getValue()))
                .collect(Collectors.toList());
    }

    private String toVectorString(float[] embedding) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < embedding.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(embedding[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    /** 带分数的 Chunk 包装类 */
    public record ScoredChunk(DocChunk chunk, double score) {
        public Long id() { return chunk.getId(); }
        public String content() { return chunk.getContent(); }
    }
}
