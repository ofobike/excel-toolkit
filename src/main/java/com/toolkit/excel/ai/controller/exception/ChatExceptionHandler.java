package com.toolkit.excel.ai.controller.exception;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.ai.controller.AdvisorChatController;
import com.toolkit.excel.ai.controller.ChatSessionController;
import com.toolkit.excel.ai.controller.OpenAIChatController;
import com.toolkit.excel.ai.controller.RagController;
import com.toolkit.excel.ai.controller.StructuredChatController;
import com.toolkit.excel.ai.controller.ToolChatController;
import com.toolkit.excel.ai.controller.WorkflowChatController;
import com.toolkit.excel.ai.controller.WorkflowGraphController;

import org.springframework.context.support.DefaultMessageSourceResolvable;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * 聊天 / RAG 接口统一异常处理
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
public class ChatExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ApiResponse<Void> handleValidation(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .map(DefaultMessageSourceResolvable::getDefaultMessage)
                .findFirst()
                .orElse("参数校验失败");
        return ApiResponse.fail(message);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ApiResponse<Void> handleIllegalArgument(IllegalArgumentException e) {
        return ApiResponse.fail(e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ApiResponse<Void> handleException(Exception e) {
        return ApiResponse.fail("服务异常：" + e.getMessage());
    }
}