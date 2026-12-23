package com.toolkit.excel.langchain4j.dto.response;


import java.util.List;

public record Lc4jRagQueryResponse(
        String question,
        String answer,
        List<Lc4jRagSource> sources
) {
}