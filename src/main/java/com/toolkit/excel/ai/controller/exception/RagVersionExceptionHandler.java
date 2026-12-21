package com.toolkit.excel.ai.controller.exception;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.ai.controller.RagVersionController;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 版本化 RAG 接口统一异常处理：只作用于 {@link RagVersionController}，
 * 不改动旧的 ChatExceptionHandler，旧接口异常行为保持不变。
 */
@RestControllerAdvice(assignableTypes = RagVersionController.class)
public class RagVersionExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(RagVersionExceptionHandler.class);

    /** 请求体 @Valid 校验失败：取第一条字段错误信息返回 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ApiResponse<Void> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(DefaultMessageSourceResolvable::getDefaultMessage)
                .findFirst()
                .orElse("参数校验失败");
        log.warn("[RAG_VERSION_ERROR] 参数校验失败 message={}", message);
        return ApiResponse.fail(message);
    }

    /** 业务参数/版本校验/文件解析等非法参数：直接返回可读原因 */
    @ExceptionHandler(IllegalArgumentException.class)
    public ApiResponse<Void> handleIllegalArgument(IllegalArgumentException e) {
        String message = StringUtils.hasText(e.getMessage()) ? e.getMessage() : "参数错误";
        log.warn("[RAG_VERSION_ERROR] 非法参数 message={}", message);
        return ApiResponse.fail(message);
    }

    /** 兜底异常：记录错误日志，返回统一失败结构 */
    @ExceptionHandler(Exception.class)
    public ApiResponse<Void> handleException(Exception e) {
        log.error("[RAG_VERSION_ERROR] 服务异常 type={} message={}",
                e.getClass().getSimpleName(), e.getMessage(), e);
        return ApiResponse.fail("服务异常：" + e.getMessage());
    }
}
