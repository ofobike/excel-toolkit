package com.toolkit.excel.langchain4j.controller;

import com.toolkit.excel.ai.dto.request.ChatRequest;
import com.toolkit.excel.ai.dto.response.ChatResponse;
import com.toolkit.excel.ai.dto.response.ChatSessionResponse;
import com.toolkit.excel.ai.entity.ChatMessage;
import com.toolkit.excel.ai.entity.PersonInfo;
import com.toolkit.excel.ai.service.chat.SseStreamService;
import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.langchain4j.service.chat.Lc4jChatService;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

@RestController
@RequestMapping("/api/lc4j/chat")
@CrossOrigin(origins = "*")
public class Lc4jChatController {

    private final Lc4jChatService lc4jChatService;
    private final SseStreamService sseStreamService;
    public Lc4jChatController(Lc4jChatService lc4jChatService, SseStreamService sseStreamService) {
        this.lc4jChatService = lc4jChatService;
        this.sseStreamService = sseStreamService;
    }
    /**
     * LangChain4j 单轮问答完整版：完全对齐 POST /api/chat/ask
     */
    @PostMapping("/ask")
    public ApiResponse<ChatResponse> ask(@Valid @RequestBody ChatRequest request) {
        String answer = lc4jChatService.chat(request.question());
        return ApiResponse.ok(new ChatResponse(request.question(), answer));
    }

    /**
     * LangChain4j 单轮流式问答：完全对齐 GET /api/chat/stream?question=...
     */
    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestParam("question") String question) {
        if (question == null || question.isBlank()) {
            return sseStreamService.errorStream("question 不能为空");
        }
        return sseStreamService.stream(lc4jChatService.streamChat(question), null);
    }

    /**
     * LangChain4j 多轮会话问答：传入相同的 conversationId 即可连续追问
     */
    @PostMapping("/session")
    public ApiResponse<ChatSessionResponse> chatInSession(@Valid @RequestBody ChatRequest request) {
        return ApiResponse.ok(lc4jChatService.chatInSession(request.conversationId(), request.question()));
    }

    /** 结构化输出：抽取单个人物信息 */
    @PostMapping("/extract/person")
    public ApiResponse<PersonInfo> extractPerson(@Valid @RequestBody ChatRequest request) {
        return ApiResponse.ok(lc4jChatService.extractPerson(request.question()));
    }

    /** 结构化输出：抽取多个人物信息 */
    @PostMapping("/extract/persons")
    public ApiResponse<List<PersonInfo>> extractPersons(@Valid @RequestBody ChatRequest request) {
        return ApiResponse.ok(lc4jChatService.extractPersons(request.question()));
    }

    /** 工具调用问答：自动触发 @Tool 方法 */
    @PostMapping("/tools")
    public ApiResponse<ChatResponse> chatWithTools(@Valid @RequestBody ChatRequest request) {
        String answer = lc4jChatService.chatWithTools(request.question());
        return ApiResponse.ok(new ChatResponse(request.question(), answer));
    }

    /** Advisor 组合测试：日志 + 顺序追踪 + 会话记忆 */
    @PostMapping("/advisors/ask")
    public ApiResponse<ChatSessionResponse> chatWithAdvisors(@Valid @RequestBody ChatRequest request) {
        return ApiResponse.ok(lc4jChatService.chatWithAdvisors(request.conversationId(), request.question()));
    }

    /** 查询指定会话的历史消息（仅用户与助手消息） */
    @GetMapping("/history")
    public ApiResponse<List<ChatMessage>> history(@RequestParam("conversationId") String conversationId) {
        return ApiResponse.ok(lc4jChatService.history(conversationId));
    }

    /** 清空指定会话的记忆 */
    @DeleteMapping("/history")
    public ApiResponse<Void> clear(@RequestParam("conversationId") String conversationId) {
        lc4jChatService.clear(conversationId);
        return ApiResponse.ok("会话已清空", null);
    }
}
