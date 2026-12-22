package com.toolkit.excel.ai.dto.response;

import java.util.List;

/**
 * RAG 检索链路 Trace 调试响应（用于可观测性与排障）
 */
public record RagTraceResponse(
        String traceId,
        String originalQuestion,
        String rewrittenQuery,
        int vectorHits,
        int keywordHits,
        List<TraceCandidate> beforeRerank,
        List<TraceCandidate> afterRerank,
        String answer,
        List<RagSource> sources,
        long searchCostMs,
        long totalCostMs
) {
    public record TraceCandidate(
            String chunkId,
            String title,
            double score
    ) {
    }
}
