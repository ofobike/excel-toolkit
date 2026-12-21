package com.toolkit.excel.ai.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 文本入库请求：title 可选，content 必填
 */
public record RagIngestRequest(
        String title,
        @NotBlank(message = "content 不能为空")
        @Size(max = 200000, message = "content 过长")
        String content
) {
}