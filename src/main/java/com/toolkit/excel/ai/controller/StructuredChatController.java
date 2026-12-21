package com.toolkit.excel.ai.controller;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.ai.dto.request.ChatRequest;
import com.toolkit.excel.ai.entity.PersonInfo;
import com.toolkit.excel.ai.service.chat.AiChatService;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 结构化输出接口示例：
 * 模型回答不再是纯文本，而是直接返回 Java 对象对应的 JSON。
 */
@RestController
@RequestMapping("/api/chat/structured")
@CrossOrigin(origins = "*")
public class StructuredChatController {

    private final AiChatService aiChatService;

    public StructuredChatController(AiChatService aiChatService) {
        this.aiChatService = aiChatService;
    }

    /** 抽取单个人物信息 */
    @PostMapping("/person")
    public ApiResponse<PersonInfo> extractPerson(@Valid @RequestBody ChatRequest request) {
        return ApiResponse.ok(aiChatService.extractPerson(request.question()));
    }

    /** 抽取多个人物信息（数组） */
    @PostMapping("/persons")
    public ApiResponse<List<PersonInfo>> extractPersons(@Valid @RequestBody ChatRequest request) {
        return ApiResponse.ok(aiChatService.extractPersons(request.question()));
    }

    /** 演示手动 BeanOutputConverter 的接口 */
    @PostMapping("/person/manual")
    public ApiResponse<PersonInfo> extractPersonManual(@Valid @RequestBody ChatRequest request) {
        return ApiResponse.ok(aiChatService.extractPersonWithConverter(request.question()));
    }
}