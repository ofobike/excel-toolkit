package com.toolkit.excel.controller;

import com.toolkit.excel.entity.ApiResponse;
import com.toolkit.excel.guard.AiRateLimitException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 功能 3：护栏限流异常处理。
 * 只处理 AiRateLimitException，不修改旧 ChatExceptionHandler；
 * 最高优先级保证优先于 ChatExceptionHandler 的 Exception 兜底匹配。
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AiGuardExceptionHandler {

    @ExceptionHandler(AiRateLimitException.class)
    public ApiResponse<Void> handleRateLimit(AiRateLimitException e) {
        return ApiResponse.fail(e.getMessage());
    }
}
