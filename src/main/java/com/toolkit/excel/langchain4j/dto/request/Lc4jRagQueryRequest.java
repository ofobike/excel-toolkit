package com.toolkit.excel.langchain4j.dto.request;


import jakarta.validation.constraints.NotBlank;

public record Lc4jRagQueryRequest(
        @NotBlank(message = "question 不能为空") String question,
        String version,
        Integer topK,
        Double minScore
) {
}
