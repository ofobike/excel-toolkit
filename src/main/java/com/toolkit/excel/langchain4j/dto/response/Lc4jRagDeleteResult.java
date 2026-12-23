package com.toolkit.excel.langchain4j.dto.response;

/**
 * LangChain4j RAG 按文件名删除结果
 */
public record Lc4jRagDeleteResult(
        String title,
        String version,
        int deletedVersions,
        int deletedVectors
) {
}
