package com.toolkit.excel.ai.controller;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.ai.dto.request.ChatRequest;
import com.toolkit.excel.ai.dto.response.WorkflowResponse;
import com.toolkit.excel.ai.service.workflow.AgentWorkflowService;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

/**
 * 多步骤编排测试接口
 */
@RestController
@RequestMapping("/api/chat/workflow")
@CrossOrigin(origins = "*")
public class WorkflowChatController {

    private final AgentWorkflowService workflowService;

    public WorkflowChatController(AgentWorkflowService workflowService) {
        this.workflowService = workflowService;
    }

    @PostMapping("/ask")
    public ApiResponse<WorkflowResponse> ask(@Valid @RequestBody ChatRequest request) {
        return ApiResponse.ok(workflowService.run(request.question()));
    }
}