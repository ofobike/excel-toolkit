package com.toolkit.excel.langchain4j.dto.request;


import jakarta.validation.constraints.NotBlank;

public record Lc4jRagQueryRequest(
        @NotBlank(message = "question 不能为空") String question,
        String version,
        Integer topK,
        Double minScore,
        /** 可选：传入后开启 Redis 多轮会话记忆；不传导化为单轮 RAG */
        String conversationId
) {
}
