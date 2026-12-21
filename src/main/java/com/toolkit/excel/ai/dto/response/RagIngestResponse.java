package com.toolkit.excel.ai.dto.response;


/**
 * 入库结果：文档标题 + 切片数量 + 是否因内容未变化而跳过
 */
public record RagIngestResponse(String title, int chunks, boolean skipped) {
}