package com.toolkit.excel.ai.controller;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.ai.dto.response.RagVersionDocumentInfo;
import com.toolkit.excel.ai.dto.request.RagVersionIngestRequest;
import com.toolkit.excel.ai.dto.response.RagVersionIngestResponse;
import com.toolkit.excel.ai.dto.request.RagVersionQueryRequest;
import com.toolkit.excel.ai.dto.response.RagVersionQueryResponse;
import com.toolkit.excel.ai.service.rag.RagService;

import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.reader.tika.TikaDocumentReader;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 版本化 RAG 接口：按 version 做 metadata 隔离的入库、上传、问答与文档管理。
 * <p>
 * 与旧 {@link RagController}（/api/rag）完全独立：
 * - 版本化文档元数据以 PostgreSQL 为事实源，业务版本号存 kb_document_version.doc_version_tag；
 * - 版本化 chunk 写入 title / section / version 三个 metadata 字段，问答时通过
 *   filterExpression 限定版本，避免不同版本文档互相串味；
 * - 本 controller 自带文件解析逻辑，未改动旧 RagController。
 */
@RestController
@RequestMapping("/api/rag/versions")
@CrossOrigin(origins = "*")
public class RagVersionController {

    private static final Logger log = LoggerFactory.getLogger(RagVersionController.class);

    /** 纯文本类扩展名：按 UTF-8 直接读取并去除 BOM */
    private static final Set<String> TEXT_EXTENSIONS = Set.of(".md", ".markdown", ".txt");

    /** 二进制文档扩展名：交给 TikaDocumentReader 解析 */
    private static final Set<String> TIKA_EXTENSIONS = Set.of(".pdf", ".doc", ".docx");

    /** 单文件大小上限：20MB */
    private static final long MAX_FILE_SIZE = 20L * 1024 * 1024;

    private final RagService ragService;

    public RagVersionController(RagService ragService) {
        this.ragService = ragService;
    }

    /**
     * 版本化文本入库（JSON）。
     * 请求体：{ "title": "...", "version": "v1.0", "content": "..." }
     */
    @PostMapping("/ingest")
    public ApiResponse<RagVersionIngestResponse> ingest(@Valid @RequestBody RagVersionIngestRequest request) {
        return ApiResponse.ok(ragService.ingestVersioned(request.title(), request.content(), request.version()));
    }

    /**
     * 版本化文件上传入库（multipart/form-data）。
     * 表单字段：file（必填）、version（必填，缺失或非法时由服务层给出友好错误）。
     * 支持 .md/.markdown/.txt（UTF-8 去 BOM 读取）以及 .pdf/.doc/.docx（Tika 解析），单文件不超过 20MB。
     * 解析成功后以文件名作为 title 调用版本化入库。
     */
    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<RagVersionIngestResponse> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "version", required = false) String version) throws IOException {

        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("文件不能为空");
        }

        if (file.getSize() > MAX_FILE_SIZE) {
            throw new IllegalArgumentException("文件大小不能超过 20MB");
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

        // 先校验 version，避免解析完大文件后才报版本格式错误
        if (!StringUtils.hasText(version)) {
            throw new IllegalArgumentException("version 不能为空");
        }

        String content = isText ? readTextFile(file) : readWithTika(file, filename);

        if (!StringUtils.hasText(content)) {
            throw new IllegalArgumentException(isTika
                    ? "未能从文件中提取到文本，可能是扫描版 PDF 或空文档"
                    : "文件内容为空");
        }

        log.info("[RAG_VERSION_UPLOAD] filename={} version={} type={} chars={}",
                filename, version.trim(), isTika ? "tika" : "text", content.length());

        return ApiResponse.ok(ragService.ingestVersioned(filename, content, version));
    }

    /** 版本化检索问答（JSON）：仅在指定 version 的 chunk 范围内检索并生成回答 */
    @PostMapping("/query")
    public ApiResponse<RagVersionQueryResponse> query(@Valid @RequestBody RagVersionQueryRequest request) {
        return ApiResponse.ok(ragService.queryVersioned(
                request.question(), request.topK(), request.version()));
    }

    /**
     * 版本化文档列表：从 PostgreSQL 事实源（doc_version_tag 非空且 READY）读取；version 可选，传入时只返回该版本。
     */
    @GetMapping("/documents")
    public ApiResponse<List<RagVersionDocumentInfo>> documents(
            @RequestParam(value = "version", required = false) String version) {
        return ApiResponse.ok(ragService.listVersionedDocuments(version));
    }

    /**
     * 删除指定 title + version 的文档：在 PostgreSQL 软删对应版本，并删除对应的 Milvus 向量。
     */
    @DeleteMapping("/documents")
    public ApiResponse<Void> deleteDocument(
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "version", required = false) String version) {
        if (!StringUtils.hasText(title)) {
            throw new IllegalArgumentException("title 不能为空");
        }
        if (!StringUtils.hasText(version)) {
            throw new IllegalArgumentException("version 不能为空");
        }
        ragService.deleteVersionedDocument(title, version);
        return ApiResponse.ok("文档已删除", null);
    }

    /** 以 UTF-8 读取 md/markdown/txt，并去掉文件头可能存在的 BOM */
    private String readTextFile(MultipartFile file) throws IOException {
        String content = new String(file.getBytes(), StandardCharsets.UTF_8);
        if (content.startsWith("\uFEFF")) {
            content = content.substring(1);
        }
        return content;
    }

    /** 使用 TikaDocumentReader 解析 pdf/doc/docx；解析失败或空文本给出友好错误 */
    private String readWithTika(MultipartFile file, String filename) {
        try {
            TikaDocumentReader reader =
                    new TikaDocumentReader(new ByteArrayResource(file.getBytes()));
            List<Document> documents = reader.get();

            String text = documents.stream()
                    .map(Document::getText)
                    .filter(StringUtils::hasText)
                    .collect(Collectors.joining("\n"));

            log.info("[RAG_VERSION_UPLOAD] tika parsed filename={} documents={} chars={}",
                    filename, documents.size(), text.length());
            return text;
        } catch (Exception e) {
            log.warn("[RAG_VERSION_UPLOAD] tika parse failed filename={} error={}",
                    filename, e.getMessage());
            throw new IllegalArgumentException("文件解析失败：" + e.getMessage());
        }
    }
}
