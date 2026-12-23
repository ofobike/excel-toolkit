package com.toolkit.excel.langchain4j.controller;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.langchain4j.dto.request.Lc4jRagQueryRequest;
import com.toolkit.excel.langchain4j.dto.response.Lc4jRagQueryResponse;
import com.toolkit.excel.langchain4j.service.rag.Lc4jDeclarativeRagService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.*;

/**
 * LangChain4j 声明式 RAG 对照接口。
 * 与手工 RAG 的 /api/lc4j/rag/query 并列，原有接口逻辑不受影响。
 */
@RestController
@RequestMapping("/api/lc4j/rag/declarative")
@CrossOrigin(origins = "*")
public class Lc4jDeclarativeRagController {

    private static final Logger log = LoggerFactory.getLogger(Lc4jDeclarativeRagController.class);

    private final Lc4jDeclarativeRagService declarativeRagService;

    public Lc4jDeclarativeRagController(Lc4jDeclarativeRagService declarativeRagService) {
        this.declarativeRagService = declarativeRagService;
    }

    @PostMapping("/query")
    public ApiResponse<Lc4jRagQueryResponse> query(@Valid @RequestBody Lc4jRagQueryRequest request) {
        log.info("[LC4J_RAG_DECLARATIVE_API] query question={} version={} topK={} minScore={} conversationId={}",
                abbreviate(request.question(), 100), request.version(), request.topK(), request.minScore(),
                request.conversationId());
        return ApiResponse.ok(declarativeRagService.query(
                request.question(), request.version(), request.topK(), request.minScore(),
                request.conversationId()));
    }

    private String abbreviate(String text, int maxLen) {
        if (text == null) return "";
        return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
    }
}
