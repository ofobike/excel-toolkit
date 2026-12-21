package com.toolkit.excel.ai.service.chat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Token 用量统计（内存版，适合学习/单实例；生产可换 Micrometer / Redis / 落库）
 */
@Component
public class TokenUsageTracker {

    private static final Logger log = LoggerFactory.getLogger(TokenUsageTracker.class);

    private final AtomicLong requests = new AtomicLong();
    private final AtomicLong promptTokens = new AtomicLong();
    private final AtomicLong completionTokens = new AtomicLong();
    private final AtomicLong totalTokens = new AtomicLong();
    private final Map<String, AtomicLong> sceneTotals = new ConcurrentHashMap<>();

    public void record(String scene, Usage usage) {
        if (usage == null) return;

        long prompt = toLong(usage.getPromptTokens());
        long completion = toLong(usage.getCompletionTokens());
        long total = toLong(usage.getTotalTokens());
        if (total == 0) total = prompt + completion;

        requests.incrementAndGet();
        promptTokens.addAndGet(prompt);
        completionTokens.addAndGet(completion);
        totalTokens.addAndGet(total);
        sceneTotals.computeIfAbsent(scene, k -> new AtomicLong()).addAndGet(total);

        log.info("[AI_USAGE] scene={} promptTokens={} completionTokens={} totalTokens={}",
                scene, prompt, completion, total);
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("requests", requests.get());
        result.put("promptTokens", promptTokens.get());
        result.put("completionTokens", completionTokens.get());
        result.put("totalTokens", totalTokens.get());
        Map<String, Long> scenes = new LinkedHashMap<>();
        sceneTotals.forEach((k, v) -> scenes.put(k, v.get()));
        result.put("sceneTotalTokens", scenes);
        return result;
    }

    private long toLong(Object value) {
        return value instanceof Number n ? n.longValue() : 0L;
    }
}