package com.toolkit.excel.ai.service.guard;


/**
 * 功能 3：令牌桶限流触发异常，由 AiGuardExceptionHandler 统一转换为 ApiResponse.fail。
 */
public class AiRateLimitException extends RuntimeException {

    public AiRateLimitException(String message) {
        super(message);
    }
}
