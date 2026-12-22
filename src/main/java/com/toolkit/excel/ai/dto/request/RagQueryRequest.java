package com.toolkit.excel.ai.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * RAG 检索问答请求；topK、conversationId 可选。
 * conversationId 格式与 AiChatService 保持一致：1-64 位字母/数字/下划线/连字符；null 或空串表示不启用多轮记忆。
 */
public record RagQueryRequest(
        @NotBlank(message = "question 不能为空")
        @Size(max = 2000, message = "question 长度不能超过 2000")
        String question,
        Integer topK,
        @Pattern(regexp = "^$|^[A-Za-z0-9_-]{1,64}$",
                message = "conversationId 只能包含字母、数字、下划线和连字符，长度 1-64")
        String conversationId
) {
    public RagQueryRequest(String question, Integer topK) {
        this(question, topK, null);
    }
}