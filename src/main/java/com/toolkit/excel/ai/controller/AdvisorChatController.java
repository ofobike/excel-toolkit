package com.toolkit.excel.ai.controller;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.ai.dto.request.ChatRequest;
import com.toolkit.excel.ai.dto.response.ChatSessionResponse;
import com.toolkit.excel.ai.service.chat.AiChatService;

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