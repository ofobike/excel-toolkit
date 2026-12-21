package com.toolkit.excel.ai.dto.response;


/**
 * 单轮问答返回结构（保持与前端现有契约兼容）。
 *
 * @param question 用户问题
 * @param answer   AI 回答
 */
public record ChatResponse(String question, String answer) {
}
