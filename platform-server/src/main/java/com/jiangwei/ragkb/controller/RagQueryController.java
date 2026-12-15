package com.jiangwei.ragkb.controller;

import com.jiangwei.ragkb.dto.ApiResponse;
import com.jiangwei.ragkb.dto.KnowledgeBaseVO;
import com.jiangwei.ragkb.dto.RagQueryRequest;
import com.jiangwei.ragkb.dto.RagResponse;
import com.jiangwei.ragkb.exception.BizException;
import com.jiangwei.ragkb.service.FullRagPipeline;
import com.jiangwei.ragkb.service.KnowledgeBaseService;
import com.jiangwei.ragkb.service.PermissionService;
import com.jiangwei.ragkb.service.RagQueryService;
import com.jiangwei.ragkb.service.RagQueryServiceV2;
import com.jiangwei.ragkb.service.RagQueryServiceV3;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/rag")
@RequiredArgsConstructor
public class RagQueryController {

    private final RagQueryService ragQueryService;

    private final RagQueryServiceV2 ragQueryServiceV2;

    private final RagQueryServiceV3 ragQueryServiceV3;

    private final FullRagPipeline fullRagPipeline;

    private final PermissionService permissionService;
    private final KnowledgeBaseService knowledgeBaseService;

//    @PostMapping("/query")
//    public ApiResponse<String> query(@RequestBody RagQueryRequest req) {
//        return ApiResponse.ok(ragQueryService.query(req.getQuestion(), req.getKbIds()));
//    }

//    @PostMapping("/query")
//    public ApiResponse<String> query(@RequestBody RagQueryRequest req) {
//        return ApiResponse.ok(ragQueryServiceV2.query(req.getQuestion(), req.getKbIds()));
//    }

//    @PostMapping("/query")
//    public ApiResponse<String> query(@RequestBody RagQueryRequest req) {
//        return ApiResponse.ok(ragQueryServiceV3.query(req.getQuestion(), req.getKbIds()));
//    }

    @PostMapping("/query")
    public ApiResponse<RagResponse> query(@RequestBody RagQueryRequest req) {
        if (req == null || req.getQuestion() == null || req.getQuestion().isBlank()) {
            throw BizException.badRequest("问题不能为空");
        }
        List<Long> kbIds = req.getKbIds();
        if (kbIds == null || kbIds.isEmpty()) {
            kbIds = knowledgeBaseService.listAccessible().stream()
                    .map(KnowledgeBaseVO::getId)
                    .toList();
            if (kbIds.isEmpty()) {
                throw BizException.forbidden("当前没有可访问的知识库");
            }
        } else {
            if (kbIds.stream().anyMatch(java.util.Objects::isNull)) {
                throw BizException.badRequest("kbIds 包含非法值");
            }
            kbIds = kbIds.stream().distinct().toList();
            kbIds.forEach(permissionService::requireRead);
        }
        return ApiResponse.ok(fullRagPipeline.query(req.getQuestion(), kbIds));
    }

}
