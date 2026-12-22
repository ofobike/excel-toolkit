package com.toolkit.excel.ai.dto.response;

import java.time.LocalDateTime;

/**
 * RAG 用户反馈记录 DTO
 */
public record RagFeedbackInfo(
        Long id,
        String question,
        String answer,
        String rating,
        String reason,
        String traceId,
        LocalDateTime createdAt
) {
}
