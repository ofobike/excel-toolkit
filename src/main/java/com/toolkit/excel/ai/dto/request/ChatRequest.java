package com.toolkit.excel.ai.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ChatRequest(
        @NotBlank(message = "question 不能为空")
        @Size(max = 2000, message = "question 长度不能超过 2000 字")
        String question,

        // 不传或传空字符串表示新会话，由后端生成 conversationId
        @Size(max = 64, message = "conversationId 长度不能超过 64")
        @Pattern(regexp = "^$|^[A-Za-z0-9_-]{1,64}$",
                message = "conversationId 只能包含字母、数字、下划线和连字符")
        String conversationId) {
}