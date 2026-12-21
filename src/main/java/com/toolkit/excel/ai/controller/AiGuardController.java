package com.toolkit.excel.ai.controller;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.ai.service.guard.AiGuardStatusService;
import com.toolkit.excel.ai.service.guard.UserContext;

import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * 护栏状态查询接口：GET /api/chat/guard/status
 * 请求头可带 X-User-Id 查看指定用户视角，没带则 anonymous。
 */
@RestController
@RequestMapping("/api/chat/guard")
@CrossOrigin(origins = "*")
public class AiGuardController {

    private final AiGuardStatusService statusService;

    public AiGuardController(AiGuardStatusService statusService) {
        this.statusService = statusService;
    }

    @GetMapping("/status")
    public ApiResponse<Map<String, Object>> status() {
        return ApiResponse.ok(statusService.status(UserContext.currentUid()));
    }
}