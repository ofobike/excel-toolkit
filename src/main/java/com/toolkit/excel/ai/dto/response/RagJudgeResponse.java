package com.toolkit.excel.ai.dto.response;

import java.util.List;

/**
 * RAG LLM-as-a-Judge 评估结果
 */
public record RagJudgeResponse(
        String question,
        String answer,
        double faithfulness,
        double answerRelevance,
        double contextPrecision,
        String reason,
        List<RagSource> sources
) {
}
