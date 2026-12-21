package com.toolkit.excel.ai.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 版本化文本入库请求：title 可选（不传时使用“未命名文档”），version 与 content 必填。
 * version 仅允许字母、数字、点、下划线、短横线，长度 1-64，用于元数据隔离与 filterExpression 白名单校验。
 */
public record RagVersionIngestRequest(
        String title,
        @NotBlank(message = "version 不能为空")
        String version,
        @NotBlank(message = "content 不能为空")
        @Size(max = 200000, message = "content 过长")
        String content
) {
}
