package com.toolkit.excel.langchain4j.dto.response;

/**
 * LangChain4j RAG 文档列表项（来自 PostgreSQL 事实源，只返回 ACTIVE 文档下的 READY 版本）
 */
public record Lc4jRagDocumentInfo(
        String title,
        String version,
        String contentHash,
        int chunks
) {
}
