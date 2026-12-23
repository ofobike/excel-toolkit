package com.toolkit.excel.langchain4j.dto.response;


public record Lc4jRagSource(
        String title,
        String version,
        Integer chunkIndex,
        Double score,
        String snippet
) {
}