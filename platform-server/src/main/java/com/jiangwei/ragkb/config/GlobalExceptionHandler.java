package com.jiangwei.ragkb.config;

import com.jiangwei.ragkb.dto.ApiResponse;
import com.jiangwei.ragkb.exception.BizException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ApiResponse<Void>> handleResponseStatus(ResponseStatusException e) {
        int status = e.getStatusCode().value();
        log.warn("[请求异常] code={}，reason={}", status, e.getReason());
        return ResponseEntity.status(status)
                .body(ApiResponse.error(status, e.getReason() == null ? "请求失败" : e.getReason()));
    }

    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResponse<Void>> handleBizException(BizException e) {
        log.warn("[业务异常] code={}，message={}", e.getCode(), e.getMessage());
        return ResponseEntity.status(e.getCode())
                .body(ApiResponse.error(e.getCode(), e.getMessage()));
    }

    @ExceptionHandler(org.springframework.web.servlet.resource.NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Void>> handleMissingResource() {
        return ResponseEntity.status(404).body(ApiResponse.error(404, "未找到请求的资源，请核对地址或服务版本"));
    }

    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
    public ResponseEntity<ApiResponse<Void>> integrity(org.springframework.dao.DataIntegrityViolationException e) {
        String reason=String.valueOf(e.getMostSpecificCause().getMessage());
        String message=reason.contains("财务期间已锁定")?"财务期间已锁定，请提交更正申请":"数据约束冲突，请检查重复凭证或原单状态";
        return ResponseEntity.status(409).body(ApiResponse.error(409,message));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleException(Exception e) {
        log.error("[系统异常] {}", e.getMessage(), e);
        return ResponseEntity.status(500)
                .body(ApiResponse.error(500, "系统内部错误，请稍后重试"));
    }
}