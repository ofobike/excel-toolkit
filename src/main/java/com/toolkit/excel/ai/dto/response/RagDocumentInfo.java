package com.toolkit.excel.ai.dto.response;


/**
 * 知识库文档列表项（从 Redis 文档注册表读取）
 */
public record RagDocumentInfo(String title, String contentHash, int chunks) {
}