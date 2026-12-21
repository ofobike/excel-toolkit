package com.toolkit.excel.ai.controller;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.ai.entity.ChatMessage;
import com.toolkit.excel.ai.dto.request.ChatRequest;
import com.toolkit.excel.ai.dto.response.ChatSessionResponse;
import com.toolkit.excel.ai.service.chat.AiChatService;
import com.toolkit.excel.ai.service.chat.SseStreamService;

import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 多轮会话聊天接口：按 conversationId 维护上下文记忆。
 */
@RestController
@RequestMapping("/api/chat/session")
@CrossOrigin(origins = "*")
public class ChatSessionController {

    private final AiChatService aiChatService;
    private final SseStreamService sseStreamService;


    public ChatSessionController(AiChatService aiChatService, SseStreamService sseStreamService) {
        this.aiChatService = aiChatService;
        this.sseStreamService = sseStreamService;
    }
    /**
     * 多轮问答：conversationId 为空时新建会话，并在返回体中回传生成的会话 ID。
     */
    @PostMapping("/ask")
    public ApiResponse<ChatSessionResponse> ask(@Valid @RequestBody ChatRequest request) {
        return ApiResponse.ok(aiChatService.chatInSession(request.conversationId(), request.question()));
    }

    /**
     * 查询指定会话的历史消息（仅用户与助手消息）。
     */
    @GetMapping("/history")
    public ApiResponse<List<ChatMessage>> history(@RequestParam("conversationId") String conversationId) {
        return ApiResponse.ok(aiChatService.history(conversationId));
    }

    /**
     * 清空指定会话的记忆。
     */
    @DeleteMapping("/history")
    public ApiResponse<Void> clear(@RequestParam("conversationId") String conversationId) {
        aiChatService.clear(conversationId);
        return ApiResponse.ok("会话已清空", null);
    }

    /**
     * 多轮流式问答：GET /api/chat/session/stream?question=...&conversationId=可选
     */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam("question") String question,
                             @RequestParam(value = "conversationId", required = false) String conversationId) {
        if (question == null || question.isBlank()) {
            return sseStreamService.errorStream("question 不能为空");
        }
        try {
            AiChatService.StreamSession session = aiChatService.streamInSession(conversationId, question);
            return sseStreamService.stream(session.deltaFlux(), session.conversationId());
        } catch (IllegalArgumentException e) {
            return sseStreamService.errorStream(e.getMessage());
        }
    }
}
