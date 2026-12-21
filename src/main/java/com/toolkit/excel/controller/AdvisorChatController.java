package com.toolkit.excel.controller;

import com.toolkit.excel.entity.ApiResponse;
import com.toolkit.excel.entity.ChatRequest;
import com.toolkit.excel.entity.ChatSessionResponse;
import com.toolkit.excel.service.AiChatService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

/**
 * Advisor 组合演示接口：日志 + 记忆 + RAG Advisor
 */
@RestController
@RequestMapping("/api/chat/advisors")
@CrossOrigin(origins = "*")
public class AdvisorChatController {

    private final AiChatService aiChatService;

    public AdvisorChatController(AiChatService aiChatService) {
        this.aiChatService = aiChatService;
    }

    @PostMapping("/ask")
    public ApiResponse<ChatSessionResponse> ask(@Valid @RequestBody ChatRequest request) {
        return ApiResponse.ok(
                aiChatService.chatWithAdvisors(request.conversationId(), request.question()));
    }
}