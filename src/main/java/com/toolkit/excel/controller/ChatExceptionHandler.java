package com.toolkit.excel.controller;

import com.toolkit.excel.entity.ApiResponse;
import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 聊天接口统一异常处理：只作用于单轮与多轮聊天控制器，不影响其他 Excel 接口。
 */
@RestControllerAdvice(assignableTypes = {
        OpenAIChatController.class,
        ChatSessionController.class,
        StructuredChatController.class
})
public class ChatExceptionHandler {

    /**
     * 参数校验失败（如 question 为空）时返回首条校验提示。
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ApiResponse<Void> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(DefaultMessageSourceResolvable::getDefaultMessage)
                .findFirst()
                .orElse("参数校验失败");
        return ApiResponse.fail(message);
    }

    /**
     * 业务参数非法（如 conversationId 格式错误）时返回具体原因。
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ApiResponse<Void> handleIllegalArgument(IllegalArgumentException e) {
        return ApiResponse.fail(e.getMessage());
    }

    /**
     * 兜底异常处理，避免聊天接口异常直接以 500 堆栈返回。
     */
    @ExceptionHandler(Exception.class)
    public ApiResponse<Void> handleException(Exception e) {
        return ApiResponse.fail("问答服务异常：" + e.getMessage());
    }
}
