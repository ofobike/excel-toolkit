package com.toolkit.excel.ai.dto.response;


/**
 * 版本化文档列表项（从 Redis 版本化注册表 rag:vdoc:* 读取）
 */
public record RagVersionDocumentInfo(String title, String version, String contentHash, int chunks) {
}
