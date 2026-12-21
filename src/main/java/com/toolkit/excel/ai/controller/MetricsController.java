package com.toolkit.excel.ai.controller;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.ai.service.chat.AiMetricsTracker;
import com.toolkit.excel.ai.service.chat.TokenUsageTracker;

import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI 可观测指标接口：AI / RAG / 工具调用统计 + Token 用量
 */
@RestController
@RequestMapping("/api/chat/metrics")
@CrossOrigin(origins = "*")
public class MetricsController {

    private final AiMetricsTracker metricsTracker;
    private final TokenUsageTracker usageTracker;

    public MetricsController(AiMetricsTracker metricsTracker, TokenUsageTracker usageTracker) {
        this.metricsTracker = metricsTracker;
        this.usageTracker = usageTracker;
    }

    @GetMapping
    public ApiResponse<Map<String, Object>> metrics() {
        Map<String, Object> data = new LinkedHashMap<>(metricsTracker.snapshot());
        data.put("tokenUsage", usageTracker.snapshot());
        return ApiResponse.ok(data);
    }
}
