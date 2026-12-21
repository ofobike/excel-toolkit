package com.toolkit.excel.ai.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * RAG 检索问答请求；topK 可选，不传用配置默认值
 */
public record RagQueryRequest(
        @NotBlank(message = "question 不能为空")
        @Size(max = 2000, message = "question 长度不能超过 2000")
        String question,
        Integer topK
) {
}