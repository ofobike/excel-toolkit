package com.toolkit.excel.ai.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * RAG 用户反馈请求（赞/踩 + 原因）。
 * question、rating 必填；answer、reason、traceId 可选，其中 traceId 对应 rag_feedback.trace_id 上限 64。
 */
public record RagFeedbackRequest(
        @NotBlank(message = "question 不能为空")
        String question,
        String answer,
        @NotBlank(message = "rating 不能为空")
        @Pattern(regexp = "UP|DOWN", message = "rating 仅支持 UP 或 DOWN")
        String rating,
        String reason,
        @Size(max = 64, message = "traceId 长度不能超过 64")
        String traceId
) {
}
