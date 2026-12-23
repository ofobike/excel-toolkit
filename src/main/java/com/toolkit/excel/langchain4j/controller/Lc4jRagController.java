package com.toolkit.excel.langchain4j.controller;

import com.toolkit.excel.common.api.ApiResponse;
import com.toolkit.excel.langchain4j.dto.request.Lc4jRagIngestRequest;
import com.toolkit.excel.langchain4j.dto.request.Lc4jRagQueryRequest;
import com.toolkit.excel.langchain4j.dto.response.Lc4jRagDeleteResult;
import com.toolkit.excel.langchain4j.dto.response.Lc4jRagDocumentInfo;
import com.toolkit.excel.langchain4j.dto.response.Lc4jRagIngestResult;
import com.toolkit.excel.langchain4j.dto.response.Lc4jRagQueryResponse;
import com.toolkit.excel.langchain4j.service.rag.Lc4jRagDocumentService;
import com.toolkit.excel.langchain4j.service.rag.Lc4jRagIngestService;
import com.toolkit.excel.langchain4j.service.rag.Lc4jRagQueryService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/lc4j/rag")
@CrossOrigin(origins = "*")
public class Lc4jRagController {

    private static final Logger log = LoggerFactory.getLogger(Lc4jRagController.class);

    private final Lc4jRagIngestService ingestService;
    private final Lc4jRagQueryService queryService;
    private final Lc4jRagDocumentService documentService;

    public Lc4jRagController(Lc4jRagIngestService ingestService,
                             Lc4jRagQueryService queryService,
                             Lc4jRagDocumentService documentService) {
        this.ingestService = ingestService;
        this.queryService = queryService;
        this.documentService = documentService;
    }

    /** 文本 / 一段话入库：application/json */
    @PostMapping(value = "/ingest", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ApiResponse<Map<String, Object>> ingest(@Valid @RequestBody Lc4jRagIngestRequest request) {
        String title = (request.title() == null || request.title().isBlank())
                ? "未命名文档" : request.title().trim();
        String version = (request.version() == null || request.version().isBlank())
                ? "default" : request.version().trim();

        log.info("[LC4J_RAG_API] ingest text title={} version={} contentLength={}",
                title, version, request.content() == null ? 0 : request.content().length());

        Lc4jRagIngestResult result = ingestService.ingestText(title, version, request.content());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("title", result.title());
        data.put("version", result.version());
        data.put("contentHash", result.contentHash());
        data.put("skipped", result.skipped());
        data.put("chunks", result.embeddingIds().size());
        data.put("embeddingIds", result.embeddingIds());
        log.info("[LC4J_RAG_API] ingest text done title={} version={} skipped={} chunks={}",
                result.title(), result.version(), result.skipped(), result.embeddingIds().size());
        return ApiResponse.ok(data);
    }

    /** 文件入库：md / markdown / txt / pdf，multipart/form-data */
    @PostMapping(value = "/ingest", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Map<String, Object>> ingestFile(
            @RequestPart("file") MultipartFile file,
            @RequestParam(value = "title", required = false) String title,
            @RequestParam(value = "version", required = false) String version) {

        String filename = (file.getOriginalFilename() == null || file.getOriginalFilename().isBlank())
                ? "未命名文件" : file.getOriginalFilename().trim();

        log.info("[LC4J_RAG_API] ingest file filename={} size={} title={} version={}",
                filename, file.getSize(), title, version);

        Lc4jRagIngestResult result = ingestService.ingestFile(file, title, version);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("filename", filename);
        data.put("title", result.title());
        data.put("version", result.version());
        data.put("contentHash", result.contentHash());
        data.put("skipped", result.skipped());
        data.put("chunks", result.embeddingIds().size());
        data.put("embeddingIds", result.embeddingIds());
        log.info("[LC4J_RAG_API] ingest file done filename={} title={} version={} skipped={} chunks={}",
                filename, result.title(), result.version(), result.skipped(), result.embeddingIds().size());
        return ApiResponse.ok(data);
    }

    /** 在线检索问答 */
    @PostMapping("/query")
    public ApiResponse<Lc4jRagQueryResponse> query(@Valid @RequestBody Lc4jRagQueryRequest request) {
        log.info("[LC4J_RAG_API] query question={} version={} topK={} minScore={} conversationId={}",
                abbreviate(request.question(), 100), request.version(), request.topK(), request.minScore(),
                request.conversationId());
        return ApiResponse.ok(queryService.query(
                request.question(), request.version(), request.topK(), request.minScore(),
                request.conversationId()));
    }

    /** 文档列表：只返回 ACTIVE 文档下的 READY 版本；version 可选 */
    @GetMapping("/documents")
    public ApiResponse<List<Lc4jRagDocumentInfo>> documents(
            @RequestParam(value = "version", required = false) String version) {
        log.info("[LC4J_RAG_API] list documents version={}", version);
        List<Lc4jRagDocumentInfo> documents = documentService.listDocuments(version);
        log.info("[LC4J_RAG_API] list documents done version={} count={}", version, documents.size());
        return ApiResponse.ok(documents);
    }

    /** 按文件名精确删除文档；version 可选，不传则删除该文件名下所有版本 */
    @DeleteMapping("/documents")
    public ApiResponse<Map<String, Object>> deleteDocument(
            @RequestParam("title") String title,
            @RequestParam(value = "version", required = false) String version) {
        log.info("[LC4J_RAG_API] delete document title={} version={}", title, version);
        Lc4jRagDeleteResult result = documentService.deleteDocument(title, version);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("title", result.title());
        data.put("version", result.version());
        data.put("deletedVersions", result.deletedVersions());
        data.put("deletedVectors", result.deletedVectors());
        log.info("[LC4J_RAG_API] delete document done title={} version={} deletedVersions={} deletedVectors={}",
                result.title(), result.version(), result.deletedVersions(), result.deletedVectors());
        return ApiResponse.ok(data);
    }

    private String abbreviate(String text, int maxLen) {
        if (text == null) return "";
        return text.length() <= maxLen ? text : text.substring(0, maxLen) + "...";
    }
}
