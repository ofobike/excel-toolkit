package com.toolkit.excel.controller;

import com.toolkit.excel.entity.ApiResponse;
import com.toolkit.excel.service.TokenUsageTracker;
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