package com.toolkit.excel.ai.controller;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.ai.dto.request.ChatRequest;
import com.toolkit.excel.ai.dto.response.ChatResponse;
import com.toolkit.excel.ai.service.chat.AiChatService;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

/**
 * Tool Calling 示例接口
 */
@RestController
@RequestMapping("/api/chat/tools")
@CrossOrigin(origins = "*")
public class ToolChatController {

    private final AiChatService aiChatService;

    public ToolChatController(AiChatService aiChatService) {
        this.aiChatService = aiChatService;
    }

    @PostMapping("/ask")
    public ApiResponse<ChatResponse> ask(@Valid @RequestBody ChatRequest request) {
        String answer = aiChatService.chatWithTools(request.question());
        return ApiResponse.ok(new ChatResponse(request.question(), answer));
    }
}