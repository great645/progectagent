package com.jiangwei.ragkb.controller;

import com.jiangwei.ragkb.dto.ApiResponse;
import com.jiangwei.ragkb.dto.RagQueryRequest;
import com.jiangwei.ragkb.dto.RagResponse;
import com.jiangwei.ragkb.service.FullRagPipeline;
import com.jiangwei.ragkb.service.PermissionService;
import com.jiangwei.ragkb.service.RagQueryService;
import com.jiangwei.ragkb.service.RagQueryServiceV2;
import com.jiangwei.ragkb.service.RagQueryServiceV3;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/rag")
@RequiredArgsConstructor
public class RagQueryController {

    private final RagQueryService ragQueryService;

    private final RagQueryServiceV2 ragQueryServiceV2;

    private final RagQueryServiceV3 ragQueryServiceV3;

    private final FullRagPipeline fullRagPipeline;

    private final PermissionService permissionService;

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
        if (req.getKbIds() != null) {
            req.getKbIds().forEach(permissionService::requireRead);
        }
        return ApiResponse.ok(fullRagPipeline.query(req.getQuestion(), req.getKbIds()));
    }

}