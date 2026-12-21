package com.toolkit.excel.ai.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 版本化检索问答请求：question 与 version 必填，topK 可选（不传用配置默认值）。
 * version 会在服务端按白名单校验后再拼接 filterExpression，防止过滤表达式注入。
 */
public record RagVersionQueryRequest(
        @NotBlank(message = "question 不能为空")
        @Size(max = 2000, message = "question 长度不能超过 2000")
        String question,
        Integer topK,
        @NotBlank(message = "version 不能为空")
        String version
) {
}
