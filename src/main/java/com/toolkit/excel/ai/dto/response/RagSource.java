package com.toolkit.excel.ai.dto.response;


/**
 * 回答引用的来源片段：
 * chunkId 对应 Milvus 的 doc_id
 */
public record RagSource(String chunkId, String title, String snippet, Double score) {
}