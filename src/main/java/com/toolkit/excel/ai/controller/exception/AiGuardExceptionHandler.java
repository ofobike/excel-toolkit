package com.toolkit.excel.ai.controller.exception;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.ai.service.guard.AiBudgetExceededException;
import com.toolkit.excel.ai.service.guard.AiRateLimitException;
import com.toolkit.excel.ai.controller.AdvisorChatController;
import com.toolkit.excel.ai.controller.ChatSessionController;
import com.toolkit.excel.ai.controller.OpenAIChatController;
import com.toolkit.excel.ai.controller.RagController;
import com.toolkit.excel.ai.controller.StructuredChatController;
import com.toolkit.excel.ai.controller.ToolChatController;
import com.toolkit.excel.ai.controller.WorkflowChatController;
import com.toolkit.excel.ai.controller.WorkflowGraphController;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import java.net.SocketTimeoutException;

/**
 * 功能 3/4/5：AI 护栏与异常人话兜底。
 * 最高优先级且仅作用于 AI 控制器（不包含 RagVersionController，版本知识库不受影响）；
 * 只声明限流/预算/模型调用异常，不覆盖参数校验、IllegalArgumentException 等旧逻辑，
 * 也不修改旧 ChatExceptionHandler。
 */
@RestControllerAdvice(assignableTypes = {
        OpenAIChatController.class,
        ChatSessionController.class,
        StructuredChatController.class,
        RagController.class,
        ToolChatController.class,
        AdvisorChatController.class,
        WorkflowChatController.class,
        WorkflowGraphController.class
})
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AiGuardExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(AiGuardExceptionHandler.class);

    /** 令牌桶限流 */
    @ExceptionHandler(AiRateLimitException.class)
    public ApiResponse<Void> handleRateLimit(AiRateLimitException e) {
        return ApiResponse.fail("请求过于频繁，请稍后再试");
    }

    /** 日预算闸 */
    @ExceptionHandler(AiBudgetExceededException.class)
    public ApiResponse<Void> handleBudgetExceeded(AiBudgetExceededException e) {
        return ApiResponse.fail("今日 AI 使用额度已用完，请明天再试");
    }

    /** 模型服务连接失败/超时等网络访问异常 */
    @ExceptionHandler(ResourceAccessException.class)
    public ApiResponse<Void> handleResourceAccess(ResourceAccessException e) {
        log.warn("[AI_FALLBACK] type={} message={}",
                e.getClass().getSimpleName(), e.getMessage());
        return ApiResponse.fail("AI 服务连接超时或不可用，请稍后重试");
    }

    /** Socket 读取超时 */
    @ExceptionHandler(SocketTimeoutException.class)
    public ApiResponse<Void> handleSocketTimeout(SocketTimeoutException e) {
        log.warn("[AI_FALLBACK] type={} message={}",
                e.getClass().getSimpleName(), e.getMessage());
        return ApiResponse.fail("AI 服务响应超时，请稍后重试");
    }

    /** 模型服务返回 HTTP 错误状态码：429 / 5xx / 其他 */
    @ExceptionHandler(RestClientResponseException.class)
    public ApiResponse<Void> handleRestClientResponse(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        log.warn("[AI_FALLBACK] type={} status={} message={}",
                e.getClass().getSimpleName(), status, e.getMessage());
        if (status == 429) {
            return ApiResponse.fail("AI 服务请求过于频繁，请稍后重试");
        }
        if (status >= 500) {
            return ApiResponse.fail("AI 服务暂时不可用，请稍后重试");
        }
        return ApiResponse.fail("AI 请求失败，请稍后重试");
    }
}
