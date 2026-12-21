package com.toolkit.excel.ai.controller;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.ai.dto.request.ChatRequest;
import com.toolkit.excel.ai.dto.response.WorkflowResponse;
import com.toolkit.excel.ai.service.workflow.WorkflowGraphService;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

/**
 * Spring AI Alibaba Graph 版多步骤编排接口
 */
@RestController
@RequestMapping("/api/chat/workflow/graph")
@CrossOrigin(origins = "*")
public class WorkflowGraphController {

    private final WorkflowGraphService workflowGraphService;

    public WorkflowGraphController(WorkflowGraphService workflowGraphService) {
        this.workflowGraphService = workflowGraphService;
    }

    @PostMapping("/ask")
    public ApiResponse<WorkflowResponse> ask(@Valid @RequestBody ChatRequest request) {
        return ApiResponse.ok(workflowGraphService.run(request.question()));
    }
}