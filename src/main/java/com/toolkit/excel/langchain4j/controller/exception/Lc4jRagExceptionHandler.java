package com.toolkit.excel.langchain4j.controller.exception;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.langchain4j.controller.Lc4jRagController;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.RateLimitException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * LangChain4j RAG 接口统一异常处理：只作用于 {@link Lc4jRagController}。
 */
@RestControllerAdvice(assignableTypes = Lc4jRagController.class)
public class Lc4jRagExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(Lc4jRagExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ApiResponse<Void> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(DefaultMessageSourceResolvable::getDefaultMessage)
                .findFirst()
                .orElse("参数校验失败");
        log.warn("[LC4J_RAG_ERROR] validation failed message={}", message);
        return ApiResponse.fail(message);
    }

    @ExceptionHandler(RateLimitException.class)
    public ApiResponse<Void> handleRateLimit(RateLimitException e) {
        log.warn("[LC4J_RAG_ERROR] embedding model rate limited message={}", e.getMessage());
        return ApiResponse.fail("模型服务请求过于频繁，请稍后重试");
    }

    @ExceptionHandler(HttpException.class)
    public ApiResponse<Void> handleHttp(HttpException e) {
        log.error("[LC4J_RAG_ERROR] model http error message={}", e.getMessage());
        return ApiResponse.fail("模型服务调用失败，请稍后重试");
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
    public ApiResponse<Void> handleBadRequest(RuntimeException e) {
        String message = StringUtils.hasText(e.getMessage()) ? e.getMessage() : "请求处理失败";
        log.warn("[LC4J_RAG_ERROR] request failed type={} message={}", e.getClass().getSimpleName(), message);
        return ApiResponse.fail(message);
    }

    @ExceptionHandler(Exception.class)
    public ApiResponse<Void> handleException(Exception e) {
        log.error("[LC4J_RAG_ERROR] service error type={} message={}",
                e.getClass().getSimpleName(), e.getMessage(), e);
        return ApiResponse.fail("服务异常：" + e.getMessage());
    }
}
