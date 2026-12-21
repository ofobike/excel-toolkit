package com.toolkit.excel.ai.dto.response;


/**
 * 多轮会话问答返回结构。
 *
 * @param conversationId 会话 ID（请求未传时由后端生成，后续请求需回传该值以延续上下文）
 * @param question       用户问题
 * @param answer         AI 回答
 */
public record ChatSessionResponse(String conversationId, String question, String answer) {
}
