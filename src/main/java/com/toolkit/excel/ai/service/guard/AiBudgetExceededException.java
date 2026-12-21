package com.toolkit.excel.ai.service.guard;


/**
 * 功能 4：按用户日预算闸触发的异常，由 AiGuardExceptionHandler 统一转换为 ApiResponse.fail。
 */
public class AiBudgetExceededException extends RuntimeException {

    public AiBudgetExceededException(String message) {
        super(message);
    }
}
