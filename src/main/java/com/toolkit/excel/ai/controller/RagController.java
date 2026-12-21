package com.toolkit.excel.ai.controller;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.ai.dto.response.RagDocumentInfo;
import com.toolkit.excel.ai.dto.request.RagIngestRequest;
import com.toolkit.excel.ai.dto.response.RagIngestResponse;
import com.toolkit.excel.ai.dto.request.RagQueryRequest;
import com.toolkit.excel.ai.dto.response.RagQueryResponse;
import com.toolkit.excel.ai.service.rag.RagService;

import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * RAG 接口：文本入库、文件上传入库、检索问答、文档管理
 */
@RestController
@RequestMapping("/api/rag")
@CrossOrigin(origins = "*")
public class RagController {

    private static final Logger log = LoggerFactory.getLogger(RagController.class);

    private static final Set<String> TEXT_EXTENSIONS = Set.of(".md", ".markdown", ".txt");
    private static final Set<String> TIKA_EXTENSIONS = Set.of(".pdf", ".doc", ".docx");
    private static final long MAX_TIKA_FILE_SIZE = 20L * 1024 * 1024;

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
     * 支持 .md/.markdown/.txt（UTF-8 读取）以及 .pdf/.doc/.docx（Tika 解析）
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

        String lower = filename.toLowerCase(Locale.ROOT);
        boolean isText = TEXT_EXTENSIONS.stream().anyMatch(lower::endsWith);
        boolean isTika = TIKA_EXTENSIONS.stream().anyMatch(lower::endsWith);

        if (!isText && !isTika) {
            throw new IllegalArgumentException(
                    "目前仅支持 .md / .markdown / .txt / .pdf / .doc / .docx 文件");
        }

        if (isTika && file.getSize() > MAX_TIKA_FILE_SIZE) {
            throw new IllegalArgumentException("PDF/Word 文件大小不能超过 20MB");
        }

        String content = isText ? readTextFile(file) : readWithTika(file, filename);

        if (!StringUtils.hasText(content)) {
            throw new IllegalArgumentException(isTika
                    ? "未能从文件中提取到文本，可能是扫描版 PDF 或空文档"
                    : "文件内容为空");
        }

        return ApiResponse.ok(ragService.ingest(filename, content));
    }

    private String readTextFile(MultipartFile file) throws IOException {
        String content = new String(file.getBytes(), StandardCharsets.UTF_8);
        if (content.startsWith("\uFEFF")) {
            content = content.substring(1);
        }
        return content;
    }

    private String readWithTika(MultipartFile file, String filename) {
        try {
            TikaDocumentReader reader =
                    new TikaDocumentReader(new ByteArrayResource(file.getBytes()));
            List<Document> documents = reader.get();

            String text = documents.stream()
                    .map(Document::getText)
                    .filter(StringUtils::hasText)
                    .collect(Collectors.joining("\n"));

            log.info("[RAG_UPLOAD] tika parsed filename={} documents={} chars={}",
                    filename, documents.size(), text.length());
            return text;
        } catch (Exception e) {
            log.warn("[RAG_UPLOAD] tika parse failed filename={} error={}",
                    filename, e.getMessage());
            throw new IllegalArgumentException("文件解析失败：" + e.getMessage());
        }
    }

    /** 检索问答 */
    @PostMapping("/query")
    public ApiResponse<RagQueryResponse> query(@Valid @RequestBody RagQueryRequest request) {
        return ApiResponse.ok(ragService.query(request.question(), request.topK()));
    }

    /** 文档列表：从 Redis 注册表读取当前知识库里的文档 */
    @GetMapping("/documents")
    public ApiResponse<List<RagDocumentInfo>> documents() {
        return ApiResponse.ok(ragService.listDocuments());
    }

    /** 删除文档：按 title 删 Milvus chunk + Redis 注册表 */
    @DeleteMapping("/documents")
    public ApiResponse<Void> deleteDocument(@RequestParam("title") String title) {
        ragService.deleteDocument(title);
        return ApiResponse.ok("文档已删除", null);
    }
}