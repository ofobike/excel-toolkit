package com.toolkit.excel.ai.controller;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.ai.service.chat.TokenUsageTracker;

import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/chat/usage")
@CrossOrigin(origins = "*")
public class UsageController {

    private final TokenUsageTracker usageTracker;

    public UsageController(TokenUsageTracker usageTracker) {
        this.usageTracker = usageTracker;
    }

    @GetMapping
    public ApiResponse<Map<String, Object>> usage() {
        return ApiResponse.ok(usageTracker.snapshot());
    }
}