package com.toolkit.excel.ai.service.chat;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * AI 链路指标统计（内存版，单实例演示用）
 */
@Component
public class AiMetricsTracker {

    private final AtomicLong aiCalls = new AtomicLong();
    private final AtomicLong aiErrors = new AtomicLong();
    private final AtomicLong aiLatencyMs = new AtomicLong();

    private final AtomicLong ragQueries = new AtomicLong();
    private final AtomicLong ragHits = new AtomicLong();
    private final AtomicLong ragFallbacks = new AtomicLong();
    private final AtomicLong ragSearchLatencyMs = new AtomicLong();
    private final AtomicLong ragLlmLatencyMs = new AtomicLong();

    private final AtomicLong toolCalls = new AtomicLong();
    private final AtomicLong toolErrors = new AtomicLong();
    private final AtomicLong toolLatencyMs = new AtomicLong();

    private final Map<String, AtomicLong> sceneCalls = new ConcurrentHashMap<>();
    private final Map<String, AtomicLong> toolCallsByName = new ConcurrentHashMap<>();

    public void recordAiCall(String scene, long costMs) {
        aiCalls.incrementAndGet();
        aiLatencyMs.addAndGet(costMs);
        sceneCalls.computeIfAbsent(scene, k -> new AtomicLong()).incrementAndGet();
    }

    public void recordAiError(String scene) {
        aiErrors.incrementAndGet();
    }

    public void recordRagQuery(boolean hit, long searchCostMs, long llmCostMs) {
        ragQueries.incrementAndGet();
        if (hit) {
            ragHits.incrementAndGet();
        } else {
            ragFallbacks.incrementAndGet();
        }
        ragSearchLatencyMs.addAndGet(searchCostMs);
        ragLlmLatencyMs.addAndGet(llmCostMs);
    }

    public void recordToolCall(String toolName, boolean success, long costMs) {
        toolCalls.incrementAndGet();
        if (!success) {
            toolErrors.incrementAndGet();
        }
        toolLatencyMs.addAndGet(costMs);
        toolCallsByName.computeIfAbsent(toolName, k -> new AtomicLong()).incrementAndGet();
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> result = new LinkedHashMap<>();

        result.put("aiCalls", aiCalls.get());
        result.put("aiErrors", aiErrors.get());
        result.put("aiTotalLatencyMs", aiLatencyMs.get());
        result.put("avgAiLatencyMs", avg(aiLatencyMs.get(), aiCalls.get()));

        Map<String, Long> scenes = new LinkedHashMap<>();
        sceneCalls.forEach((k, v) -> scenes.put(k, v.get()));
        result.put("sceneCalls", scenes);

        result.put("ragQueries", ragQueries.get());
        result.put("ragHits", ragHits.get());
        result.put("ragFallbacks", ragFallbacks.get());
        result.put("ragSearchTotalMs", ragSearchLatencyMs.get());
        result.put("ragLlmTotalMs", ragLlmLatencyMs.get());
        result.put("avgRagSearchMs", avg(ragSearchLatencyMs.get(), ragQueries.get()));
        result.put("avgRagLlmMs", avg(ragLlmLatencyMs.get(), ragHits.get()));

        result.put("toolCalls", toolCalls.get());
        result.put("toolErrors", toolErrors.get());
        result.put("toolTotalLatencyMs", toolLatencyMs.get());
        result.put("avgToolLatencyMs", avg(toolLatencyMs.get(), toolCalls.get()));

        Map<String, Long> tools = new LinkedHashMap<>();
        toolCallsByName.forEach((k, v) -> tools.put(k, v.get()));
        result.put("toolCallsByName", tools);

        return result;
    }

    private long avg(long total, long count) {
        return count <= 0 ? 0 : total / count;
    }
}
