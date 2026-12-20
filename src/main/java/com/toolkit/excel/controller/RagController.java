package com.toolkit.excel.controller;

import com.toolkit.excel.entity.ApiResponse;
import com.toolkit.excel.entity.RagIngestRequest;
import com.toolkit.excel.entity.RagIngestResponse;
import com.toolkit.excel.entity.RagQueryRequest;
import com.toolkit.excel.entity.RagQueryResponse;
import com.toolkit.excel.service.RagService;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * RAG 接口：文本入库、文件上传入库、检索问答
 */
@RestController
@RequestMapping("/api/rag")
@CrossOrigin(origins = "*")
public class RagController {

    /** 暂时支持的文本类文件后缀（PDF/Word 后续接 Tika） */
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of(".md", ".markdown", ".txt");

    private final RagService ragService;

    public RagController(RagService ragService) {
        this.ragService = ragService;
    }

    /** 文本入库（JSON） */
    @PostMapping("/ingest")
    public ApiResponse<RagIngestResponse> ingest(@Valid @RequestBody RagIngestRequest request) {
        return ApiResponse.ok(ragService.ingest(request.title(), request.content()));
    }

    /**
     * 文件上传入库（multipart/form-data，表单字段名 file）
     * 目前仅支持 .md / .markdown / .txt，按 UTF-8 读取内容
     */
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<RagIngestResponse> upload(@RequestParam("file") MultipartFile file)
            throws IOException {

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("文件不能为空");
        }

        String filename = StringUtils.hasText(file.getOriginalFilename())
                ? file.getOriginalFilename().trim()
                : "未命名文档.md";

        String lower = filename.toLowerCase();
        boolean allowed = ALLOWED_EXTENSIONS.stream().anyMatch(lower::endsWith);
        if (!allowed) {
            throw new IllegalArgumentException("目前仅支持 .md / .markdown / .txt 文件");
        }

        String content = new String(file.getBytes(), StandardCharsets.UTF_8);
        // 去掉 UTF-8 BOM，避免开头出现不可见字符
        if (content.startsWith("\uFEFF")) {
            content = content.substring(1);
        }
        if (!StringUtils.hasText(content)) {
            throw new IllegalArgumentException("文件内容为空");
        }

        // 用文件名作为 title（sources 里展示用）
        return ApiResponse.ok(ragService.ingest(filename, content));
    }

    /** 检索问答 */
    @PostMapping("/query")
    public ApiResponse<RagQueryResponse> query(@Valid @RequestBody RagQueryRequest request) {
        return ApiResponse.ok(ragService.query(request.question(), request.topK()));
    }
}