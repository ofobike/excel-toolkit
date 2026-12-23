package com.toolkit.excel.langchain4j.dto.response;

import java.util.List;

public record Lc4jRagIngestResult(
        String title,
        String version,
        String contentHash,
        boolean skipped,
        List<String> embeddingIds
) {
}
