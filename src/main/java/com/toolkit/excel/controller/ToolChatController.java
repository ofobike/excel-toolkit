package com.toolkit.excel.controller;

import com.toolkit.excel.entity.ApiResponse;
import com.toolkit.excel.entity.ChatRequest;
import com.toolkit.excel.entity.ChatResponse;
import com.toolkit.excel.service.AiChatService;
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