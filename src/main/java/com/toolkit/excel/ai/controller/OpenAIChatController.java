package com.toolkit.excel.ai.controller;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.ai.dto.request.ChatRequest;
import com.toolkit.excel.ai.dto.response.ChatResponse;
import com.toolkit.excel.ai.service.chat.AiChatService;
import com.toolkit.excel.ai.service.chat.SseStreamService;

import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 单轮问答接口（保持前端已用契约不变）。
 */
@RestController
@RequestMapping("/api/chat")
@CrossOrigin(origins = "*")
public class OpenAIChatController {

    private final AiChatService aiChatService;
    private final SseStreamService sseStreamService;


    public OpenAIChatController(AiChatService aiChatService, SseStreamService sseStreamService) {
        this.aiChatService = aiChatService;
        this.sseStreamService = sseStreamService;
    }

    /**
     * 单轮问答：只取 question 字段，不读写会话记忆。
     */
    @PostMapping("/ask")
    public ApiResponse<ChatResponse> ask(@Valid @RequestBody ChatRequest request) {
        String answer = aiChatService.chat(request.question());
        return ApiResponse.ok(new ChatResponse(request.question(), answer));
    }
    /**
     * 单轮流式问答：GET /api/chat/stream?question=...
     * 返回 text/event-stream，事件：meta → delta → done / error
     */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam("question") String question) {
        if (question == null || question.isBlank()) {
            return sseStreamService.errorStream("question 不能为空");
        }
        return sseStreamService.stream(aiChatService.streamChat(question), null);
    }
}
