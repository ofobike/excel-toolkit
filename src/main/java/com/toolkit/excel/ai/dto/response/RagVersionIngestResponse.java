package com.toolkit.excel.ai.dto.response;


/**
 * 版本化入库结果：文档标题 + 版本 + 切片数量 + 是否因同 title+version 内容未变化而跳过
 */
public record RagVersionIngestResponse(String title, String version, int chunks, boolean skipped) {
}
