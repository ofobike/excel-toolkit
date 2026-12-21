package com.toolkit.excel.ai.dto.response;

import java.util.List;

/**
 * 多步骤工作流返回：
 * question 用户问题、intent 识别意图、steps 执行步骤记录、answer 最终回答
 */
public record WorkflowResponse(
        String question,
        String intent,
        List<String> steps,
        String answer
) {
}