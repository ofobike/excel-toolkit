package com.toolkit.excel.controller;

import com.toolkit.excel.entity.ApiResponse;
import com.toolkit.excel.entity.ChatRequest;
import com.toolkit.excel.entity.WorkflowResponse;
import com.toolkit.excel.service.AgentWorkflowService;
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