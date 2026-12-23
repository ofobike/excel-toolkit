package com.toolkit.excel.langchain4j.service.rag;

import com.toolkit.excel.ai.dto.response.RagDocumentInfo;
import com.toolkit.excel.langchain4j.dto.response.Lc4jRagIngestResult;
import com.toolkit.excel.repository.RagMetadataRepository;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentSplitter;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.document.parser.apache.tika.ApacheTikaDocumentParser;
import dev.langchain4j.data.document.splitter.DocumentSplitters;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStore;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * LangChain4j RAG 离线入库。
 *
 * <p>线上幂等规则（按 PostgreSQL 事实源 + Redisson 分布式锁）：</p>
 * <ul>
 *     <li>version 可以不传，不传时归一化为 {@code default}；</li>
 *     <li>同租户/知识库/标题/版本且内容哈希相同，且版本状态为 READY → 幂等跳过；</li>
 *     <li>不同标题/版本但内容哈希相同且已存在 ACTIVE READY 文档 → 幂等跳过，避免改名重复入库；</li>
 *     <li>同标题/版本内容变化 → 先写新版本向量，原子激活新版本后再删除旧版本向量；</li>
 *     <li>只有 READY 完整版本才允许命中幂等，PENDING/PROCESSING/FAILED 允许重试，避免半成品被误判为已完成。</li>
 * </ul>
 */
@Service
public class Lc4jRagIngestService {

    private static final Logger log = LoggerFactory.getLogger(Lc4jRagIngestService.class);

    /** 当前学习模块暂用默认租户/知识库；线上应从登录上下文或知识库配置中获取 */
    private static final String TENANT_ID = "default";
    private static final String KB_ID = "default";

    private static final long MAX_FILE_SIZE = 20L * 1024 * 1024;
    private static final int MAX_TITLE_LENGTH = 255;
    private static final int MAX_CONTENT_LENGTH = 200_000;
    /** 版本号白名单：字母、数字、点、下划线、短横线，1~64 位，防止超长/非法字符写入数据库 */
    private static final Pattern VERSION_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("md", "markdown", "txt", "pdf");

    private final EmbeddingModel embeddingModel;
    private final EmbeddingStore<TextSegment> embeddingStore;
    private final JdbcTemplate jdbcTemplate;
    private final RedissonClient redissonClient;
    private final RagMetadataRepository ragMetadataRepository;
    private final TransactionTemplate transactionTemplate;
    private final String embeddingModelName;
    private final int dimension;

    public Lc4jRagIngestService(
            @Qualifier("lc4jEmbeddingModel") EmbeddingModel embeddingModel,
            @Qualifier("lc4jEmbeddingStore") EmbeddingStore<TextSegment> embeddingStore,
            JdbcTemplate jdbcTemplate,
            RedissonClient redissonClient,
            RagMetadataRepository ragMetadataRepository,
            PlatformTransactionManager transactionManager,
            @Value("${langchain4j.open-ai.embedding-model.model-name:qwen3.7-text-embedding-flash}") String embeddingModelName,
            @Value("${lc4j.rag.pgvector.dimension:1024}") int dimension) {
        this.embeddingModel = embeddingModel;
        this.embeddingStore = embeddingStore;
        this.jdbcTemplate = jdbcTemplate;
        this.redissonClient = redissonClient;
        this.ragMetadataRepository = ragMetadataRepository;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.embeddingModelName = embeddingModelName;
        this.dimension = dimension;
    }

    /** 文本 / 一段话入库；title、version 可不传，version 默认 default */
    public Lc4jRagIngestResult ingestText(String title, String version, String content) {
        String safeTitle = normalizeTitle(title);
        String safeVersion = normalizeVersion(version);
        validateCommon(safeTitle, safeVersion, content);

        log.info("[LC4J_RAG_INGEST] start type=text title={} version={} contentLength={}",
                safeTitle, safeVersion, content.length());
        try {
            return store(safeTitle, safeVersion, content.trim());
        } catch (RuntimeException e) {
            log.error("[LC4J_RAG_INGEST] failed type=text title={} version={} error={}",
                    safeTitle, safeVersion, e.getMessage(), e);
            throw e;
        }
    }

    /** 文件入库：md / markdown / txt / pdf；title、version 可不传，title 默认取文件名，version 默认 default */
    public Lc4jRagIngestResult ingestFile(MultipartFile file, String title, String version) {
        String filename = (file == null || file.getOriginalFilename() == null || file.getOriginalFilename().isBlank())
                ? "未命名文件" : file.getOriginalFilename().trim();
        String ext = extensionOf(filename);
        log.info("[LC4J_RAG_INGEST] start type=file filename={} ext={} size={} title={} version={}",
                filename, ext, file == null ? 0 : file.getSize(), title, version);

        if (file == null || file.isEmpty()) {
            log.warn("[LC4J_RAG_INGEST] rejected type=file filename={} reason=empty_file", filename);
            throw new IllegalArgumentException("上传文件不能为空");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            log.warn("[LC4J_RAG_INGEST] rejected type=file filename={} size={} reason=file_too_large",
                    filename, file.getSize());
            throw new IllegalArgumentException("文件大小不能超过 20MB");
        }
        if (!ALLOWED_EXTENSIONS.contains(ext)) {
            log.warn("[LC4J_RAG_INGEST] rejected type=file filename={} ext={} reason=unsupported_extension",
                    filename, ext);
            throw new IllegalArgumentException("仅支持 md / markdown / txt / pdf 文件");
        }

        String safeTitle = (title == null || title.isBlank())
                ? filename.replaceFirst("\\.[^.]+$", "")
                : title.trim();
        String safeVersion = normalizeVersion(version);

        try {
            long parseStart = System.currentTimeMillis();
            String content = "pdf".equals(ext) ? parsePdf(file) : readTextFile(file);
            long parseCost = System.currentTimeMillis() - parseStart;
            log.info("[LC4J_RAG_INGEST] parsed type=file filename={} ext={} parseCost={}ms contentLength={}",
                    filename, ext, parseCost, content == null ? 0 : content.length());

            if (content == null || content.isBlank()) {
                log.warn("[LC4J_RAG_INGEST] rejected type=file filename={} reason=empty_content_after_parse",
                        filename);
                throw new IllegalArgumentException("文档内容为空，或 PDF 未解析出文本（扫描版 PDF 暂不支持 OCR）");
            }
            validateCommon(safeTitle, safeVersion, content.trim());
            return store(safeTitle, safeVersion, content.trim());
        } catch (RuntimeException e) {
            log.error("[LC4J_RAG_INGEST] failed type=file filename={} title={} version={} error={}",
                    filename, safeTitle, safeVersion, e.getMessage(), e);
            throw e;
        }
    }

    /**
     * 线上幂等入库主流程。
     * 关键原则：幂等判断只认可 PostgreSQL 事实表中的 READY 完整版本，不能仅凭向量表里出现 contentHash 就跳过。
     */
    private Lc4jRagIngestResult store(String safeTitle, String safeVersion, String content) {
        long totalStart = System.currentTimeMillis();
        String contentHash = sha256(content);
        String idempotencyKey = sha256(TENANT_ID + ":" + KB_ID + ":" + safeTitle + ":" + safeVersion + ":" + contentHash);

        // 三把锁：
        // 1. title 级锁：防同文件名的入库与删除并发冲突；
        // 2. 文档版本锁：防同 title+version 并发；
        // 3. 内容哈希锁：防不同 title 同内容并发重复入库。
        // leaseTime=-1 启用 Redisson Watchdog 自动续期，避免 embedding 耗时超过租期。
        RLock titleLock = redissonClient.getLock("lc4j:lock:rag:title:" + TENANT_ID + ":" + KB_ID + ":"
                + sha256(safeTitle).substring(0, 24));
        RLock docLock = redissonClient.getLock("lc4j:lock:rag:doc:" + TENANT_ID + ":" + KB_ID + ":"
                + sha256(safeTitle + "::" + safeVersion).substring(0, 24));
        RLock contentLock = redissonClient.getLock("lc4j:lock:rag:content:" + TENANT_ID + ":" + KB_ID + ":"
                + contentHash.substring(0, 32));
        RLock multiLock = redissonClient.getMultiLock(titleLock, docLock, contentLock);
        boolean locked = false;

        try {
            locked = multiLock.tryLock(3, -1, TimeUnit.SECONDS);
            if (!locked) {
                log.warn("[LC4J_RAG_INGEST] lock timeout title={} version={}", safeTitle, safeVersion);
                throw new IllegalStateException("文档正在入库中，请稍后再试");
            }

            // 1. 同 title + version：PostgreSQL 事实源 READY 版本命中且内容哈希相同 → 幂等跳过
            Optional<RagMetadataRepository.ActiveVersion> activeSame = ragMetadataRepository
                    .findActiveVersionByTag(TENANT_ID, KB_ID, safeTitle, safeVersion);
            if (activeSame.isPresent() && contentHash.equals(activeSame.get().contentHash())) {
                List<String> existingIds = findEmbeddingIdsByVersionId(activeSame.get().versionId());
                log.info("[LC4J_RAG_INGEST] idempotent skip sameTitleVersion title={} version={} contentHash={} chunks={}",
                        safeTitle, safeVersion, contentHash, existingIds.size());
                return new Lc4jRagIngestResult(safeTitle, safeVersion, contentHash, true, existingIds);
            }

            // 2. 跨标题/版本内容查重：只认可 ACTIVE 文档当前 READY 版本，避免改名重复入库
            Optional<RagDocumentInfo> duplicate = ragMetadataRepository
                    .findActiveByContentHash(TENANT_ID, KB_ID, contentHash);
            if (duplicate.isPresent()) {
                RagDocumentInfo dup = duplicate.get();
                Optional<RagMetadataRepository.ActiveVersion> dupActive = ragMetadataRepository
                        .findActiveVersion(TENANT_ID, KB_ID, dup.title());
                Long dupVersionId = dupActive.map(RagMetadataRepository.ActiveVersion::versionId).orElse(null);
                String dupVersion = dupVersionId == null
                        ? safeVersion : findVersionTag(dupVersionId, safeVersion);
                List<String> existingIds = dupVersionId == null
                        ? List.of() : findEmbeddingIdsByVersionId(dupVersionId);
                log.info("[LC4J_RAG_INGEST] idempotent skip duplicateContent newTitle={} newVersion={} existingTitle={} existingVersion={} contentHash={} chunks={}",
                        safeTitle, safeVersion, dup.title(), dupVersion, contentHash, existingIds.size());
                return new Lc4jRagIngestResult(dup.title(), dupVersion, contentHash, true, existingIds);
            }

            // 3. 先记录旧向量 ID（用于新版本 READY 后删除）；没有事实表的历史 demo 数据也一并兼容清理
            Long oldVersionId = activeSame.map(RagMetadataRepository.ActiveVersion::versionId).orElse(null);
            List<String> oldEmbeddingIds = new ArrayList<>();
            if (oldVersionId != null) {
                oldEmbeddingIds.addAll(findEmbeddingIdsByVersionId(oldVersionId));
            }
            oldEmbeddingIds.addAll(findEmbeddingIdsByTitleVersion(safeTitle, safeVersion));
            oldEmbeddingIds = oldEmbeddingIds.stream().distinct().toList();

            // 4. 切片（在创建版本记录前切片，chunk_count 记录准确数量）
            Metadata metadata = Metadata.from(Map.of(
                    "title", safeTitle,
                    "version", safeVersion,
                    "contentHash", contentHash
            ));
            Document document = Document.from(content, metadata);
            DocumentSplitter splitter = DocumentSplitters.recursive(400, 0);
            List<TextSegment> segments = splitter.split(document);
            if (segments.isEmpty()) {
                throw new IllegalArgumentException("文档切片结果为空");
            }
            log.info("[LC4J_RAG_INGEST] split title={} version={} segments={} previousChunks={}",
                    safeTitle, safeVersion, segments.size(), oldEmbeddingIds.size());

            // 5. 写入 PostgreSQL 事实源：文档、PENDING 版本、PROCESSING 任务
            Long documentId = ragMetadataRepository.getOrCreateDocument(TENANT_ID, KB_ID, safeTitle);
            Long versionId = ragMetadataRepository.createVersion(documentId, contentHash, segments.size(), safeVersion);
            jdbcTemplate.update("UPDATE kb_document_version SET status = 'PROCESSING' WHERE id = ?", versionId);
            ragMetadataRepository.recordJob(TENANT_ID, KB_ID, documentId, versionId, idempotencyKey, "PROCESSING", null);

            List<String> newEmbeddingIds = new ArrayList<>();
            boolean activated = false;
            try {
                // 6. 先写入 kb_chunk 切片元数据，并构造带 chunkId / contentHash 的 TextSegment
                List<TextSegment> enrichedSegments = new ArrayList<>(segments.size());
                List<String> chunkIds = new ArrayList<>(segments.size());
                for (int i = 0; i < segments.size(); i++) {
                    TextSegment segment = segments.get(i);
                    String chunkText = segment.text();
                    String chunkId = sha256(safeTitle + "::" + safeVersion + "::" + contentHash + ":" + i)
                            .substring(0, 32);
                    chunkIds.add(chunkId);

                    jdbcTemplate.update("""
                            INSERT INTO kb_chunk (id, version_id, chunk_index, section, content_hash, text, token_count)
                            VALUES (?, ?, ?, ?, ?, ?, ?)
                            ON CONFLICT (id) DO UPDATE SET
                                version_id = EXCLUDED.version_id,
                                chunk_index = EXCLUDED.chunk_index,
                                section = EXCLUDED.section,
                                content_hash = EXCLUDED.content_hash,
                                text = EXCLUDED.text,
                                token_count = EXCLUDED.token_count
                            """, chunkId, versionId, i, "正文", sha256(chunkText), chunkText, chunkText.length());

                    Metadata segmentMetadata = Metadata.from(Map.of(
                            "title", safeTitle,
                            "version", safeVersion,
                            "chunkIndex", String.valueOf(i),
                            "contentHash", contentHash,
                            "chunkId", chunkId
                    ));
                    enrichedSegments.add(TextSegment.from(chunkText, segmentMetadata));
                }

                // 7. 批量 embedding：一次 embedAll，由 OpenAiEmbeddingModel 按 maxSegmentsPerBatch(32) 分批发请求，
                //    避免逐片调用导致大文档触发供应商限流（例如 100 次/窗口）
                long embedStart = System.currentTimeMillis();
                List<Embedding> embeddings = embeddingModel.embedAll(enrichedSegments).content();
                long embedCost = System.currentTimeMillis() - embedStart;
                if (embeddings == null || embeddings.size() != enrichedSegments.size()) {
                    throw new IllegalStateException("embedding 返回数量与切片数量不一致: expected="
                            + enrichedSegments.size() + " actual=" + (embeddings == null ? 0 : embeddings.size()));
                }
                log.info("[LC4J_RAG_INGEST] embed batch done title={} version={} chunks={} embedCost={}ms",
                        safeTitle, safeVersion, embeddings.size(), embedCost);

                // 8. 逐片写入向量表并回填 V7 关联列
                for (int i = 0; i < enrichedSegments.size(); i++) {
                    TextSegment enriched = enrichedSegments.get(i);
                    String chunkId = chunkIds.get(i);
                    String embeddingId = embeddingStore.add(embeddings.get(i), enriched);
                    newEmbeddingIds.add(embeddingId);

                    jdbcTemplate.update("""
                            UPDATE kb_chunk_embedding
                               SET document_id = ?,
                                   version_id = ?,
                                   doc_version_tag = ?,
                                   chunk_id = ?,
                                   embedding_model = ?,
                                   dimension = ?
                             WHERE embedding_id = ?::uuid
                            """, documentId, versionId, safeVersion, chunkId,
                            embeddingModelName, dimension, embeddingId);

                    log.debug("[LC4J_RAG_INGEST] chunk stored title={} version={} index={} chars={} id={} chunkId={}",
                            safeTitle, safeVersion, i, enriched.text().length(), embeddingId, chunkId);
                }

                // 7. 全部切片写入完成后再原子激活新版本：
                //    - 先将同 title+version 的旧 READY 版本标记 DELETED，再激活新版本，满足 V8 唯一索引约束；
                //    - 两者放在同一个数据库事务里，失败时旧 READY 版本保持不变。
                transactionTemplate.executeWithoutResult(status -> {
                    jdbcTemplate.update("""
                            UPDATE kb_document_version
                               SET status = 'DELETED'
                             WHERE document_id = ?
                               AND doc_version_tag = ?
                               AND id <> ?
                               AND status = 'READY'
                            """, documentId, safeVersion, versionId);
                    ragMetadataRepository.activateVersion(documentId, versionId);
                });
                activated = true;

                // 激活之后的任务状态/旧向量清理属于收尾动作：失败只记录日志，不再回滚已 READY 的新版本
                try {
                    ragMetadataRepository.recordJob(TENANT_ID, KB_ID, documentId, versionId,
                            idempotencyKey, "READY", null);
                } catch (Exception jobError) {
                    log.error("[LC4J_RAG_INGEST] record READY job failed title={} versionId={} error={}",
                            safeTitle, versionId, jobError.getMessage(), jobError);
                }

                // 8. 新版本 READY 后才删除旧向量，避免中途失败丢数据
                if (!oldEmbeddingIds.isEmpty()) {
                    try {
                        embeddingStore.removeAll(oldEmbeddingIds);
                        log.info("[LC4J_RAG_INGEST] replaced old vectors title={} version={} removed={}",
                                safeTitle, safeVersion, oldEmbeddingIds.size());
                    } catch (Exception cleanupOldError) {
                        log.error("[LC4J_RAG_INGEST] remove old vectors failed title={} version={} oldIds={} error={}",
                                safeTitle, safeVersion, oldEmbeddingIds.size(), cleanupOldError.getMessage(), cleanupOldError);
                    }
                }

                log.info("[LC4J_RAG_INGEST] done title={} version={} documentId={} versionId={} stored={} skipped=false contentHash={} embedCost={}ms totalCost={}ms",
                        safeTitle, safeVersion, documentId, versionId, newEmbeddingIds.size(), contentHash,
                        embedCost, System.currentTimeMillis() - totalStart);
                return new Lc4jRagIngestResult(safeTitle, safeVersion, contentHash, false, newEmbeddingIds);
            } catch (Exception e) {
                // 仅在激活前失败时回滚本次写入；激活后的收尾失败不会进入这里（已在上面单独兜底）
                if (!activated) {
                    cleanupFailedIngest(newEmbeddingIds, versionId, documentId, idempotencyKey, e);
                } else {
                    log.error("[LC4J_RAG_INGEST] post-activation step failed title={} versionId={} error={}",
                            safeTitle, versionId, e.getMessage(), e);
                }
                throw e;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("获取入库锁被中断", e);
        } finally {
            if (locked && multiLock.isHeldByCurrentThread()) {
                multiLock.unlock();
            }
        }
    }

    private void cleanupFailedIngest(List<String> newEmbeddingIds, Long versionId, Long documentId,
                                     String idempotencyKey, Exception cause) {
        try {
            if (!newEmbeddingIds.isEmpty()) {
                embeddingStore.removeAll(newEmbeddingIds);
            }
            jdbcTemplate.update("DELETE FROM kb_chunk WHERE version_id = ?", versionId);
            jdbcTemplate.update(
                    "UPDATE kb_document_version SET status = 'FAILED', error_message = ? WHERE id = ?",
                    truncate(cause.getMessage(), 1000), versionId);
            ragMetadataRepository.recordJob(TENANT_ID, KB_ID, documentId, versionId, idempotencyKey,
                    "FAILED", truncate(cause.getMessage(), 1000));
            log.warn("[LC4J_RAG_INGEST] cleanup finished versionId={} removedVectors={}",
                    versionId, newEmbeddingIds.size());
        } catch (Exception cleanupError) {
            log.error("[LC4J_RAG_INGEST] cleanup failed versionId={} error={}",
                    versionId, cleanupError.getMessage(), cleanupError);
        }
    }

    private List<String> findEmbeddingIdsByVersionId(Long versionId) {
        return jdbcTemplate.queryForList("""
                SELECT embedding_id::text
                  FROM kb_chunk_embedding
                 WHERE version_id = ?
                 ORDER BY chunk_id NULLS LAST, embedding_id
                """, String.class, versionId);
    }

    private List<String> findEmbeddingIdsByTitleVersion(String title, String version) {
        return jdbcTemplate.queryForList("""
                SELECT embedding_id::text
                  FROM kb_chunk_embedding
                 WHERE metadata->>'title' = ?
                   AND metadata->>'version' = ?
                 ORDER BY created_at, embedding_id
                """, String.class, title, version);
    }

    private String findVersionTag(Long versionId, String fallback) {
        List<String> tags = jdbcTemplate.queryForList(
                "SELECT doc_version_tag FROM kb_document_version WHERE id = ?",
                String.class, versionId);
        return tags.isEmpty() || tags.get(0) == null ? fallback : tags.get(0);
    }

    private void validateCommon(String title, String version, String content) {
        if (title.length() > MAX_TITLE_LENGTH) {
            throw new IllegalArgumentException("title 长度不能超过 " + MAX_TITLE_LENGTH);
        }
        if (!VERSION_PATTERN.matcher(version).matches()) {
            throw new IllegalArgumentException("version 只允许字母、数字、点、下划线、短横线，长度 1-64");
        }
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("文档内容不能为空");
        }
        if (content.length() > MAX_CONTENT_LENGTH) {
            throw new IllegalArgumentException("文档内容长度不能超过 " + MAX_CONTENT_LENGTH);
        }
    }

    private String parsePdf(MultipartFile file) {
        try (InputStream inputStream = file.getInputStream()) {
            Document document = new ApacheTikaDocumentParser().parse(inputStream);
            return document == null ? null : document.text();
        } catch (Exception e) {
            log.error("[LC4J_RAG_INGEST] pdf parse failed filename={} error={}",
                    file.getOriginalFilename(), e.getMessage(), e);
            throw new IllegalArgumentException("PDF 解析失败：" + e.getMessage(), e);
        }
    }

    private String readTextFile(MultipartFile file) {
        try {
            String text = new String(file.getBytes(), StandardCharsets.UTF_8);
            if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
                text = text.substring(1);
            }
            return text;
        } catch (IOException e) {
            log.error("[LC4J_RAG_INGEST] text read failed filename={} error={}",
                    file.getOriginalFilename(), e.getMessage(), e);
            throw new IllegalArgumentException("读取文件失败：" + e.getMessage(), e);
        }
    }

    private String extensionOf(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot < 0 ? "" : filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** title 可不传：缺省统一为“未命名文档” */
    private String normalizeTitle(String title) {
        return (title == null || title.isBlank()) ? "未命名文档" : title.trim();
    }

    /** version 可不传：缺省统一为 default，保证幂等键、数据库版本标签一致 */
    private String normalizeVersion(String version) {
        return (version == null || version.isBlank()) ? "default" : version.trim();
    }

    private String truncate(String text, int maxLen) {
        if (text == null) return null;
        return text.length() <= maxLen ? text : text.substring(0, maxLen);
    }

    private String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
