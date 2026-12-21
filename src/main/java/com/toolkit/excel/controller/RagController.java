package com.toolkit.excel.controller;

import com.toolkit.excel.entity.ApiResponse;
import com.toolkit.excel.entity.RagIngestRequest;
import com.toolkit.excel.entity.RagIngestResponse;
import com.toolkit.excel.entity.RagQueryRequest;
import com.toolkit.excel.entity.RagQueryResponse;
import com.toolkit.excel.service.RagService;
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
 * RAG 接口：文本入库、文件上传入库、检索问答
 */
@RestController
@RequestMapping("/api/rag")
@CrossOrigin(origins = "*")
public class RagController {

    private static final Logger log = LoggerFactory.getLogger(RagController.class);

    /** 文本类文件：按 UTF-8 直接读取，保留 Markdown 标题结构 */
    private static final Set<String> TEXT_EXTENSIONS = Set.of(".md", ".markdown", ".txt");

    /** 办公文档：用 Tika 提取纯文本 */
    private static final Set<String> TIKA_EXTENSIONS = Set.of(".pdf", ".doc", ".docx");

    /** 办公文档大小限制：20MB */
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

        // 用文件名作为 title（sources 里展示用）
        return ApiResponse.ok(ragService.ingest(filename, content));
    }

    /** 文本文件：按 UTF-8 读取，去掉 BOM */
    private String readTextFile(MultipartFile file) throws IOException {
        String content = new String(file.getBytes(), StandardCharsets.UTF_8);
        if (content.startsWith("\uFEFF")) {
            content = content.substring(1);
        }
        return content;
    }

    /** PDF/Word：用 Spring AI 的 TikaDocumentReader 提取文本 */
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
}