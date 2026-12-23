package com.toolkit.excel.repository;

import com.toolkit.excel.ai.dto.response.IngestionJobInfo;
import com.toolkit.excel.ai.dto.response.RagDocumentInfo;
import com.toolkit.excel.ai.dto.response.RagFeedbackInfo;
import com.toolkit.excel.ai.dto.response.RagVersionDocumentInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * RAG 知识库元数据仓储（PostgreSQL 事实源）
 * 负责管理 kb_document、kb_document_version、kb_chunk、ingestion_job 四张表。
 */
@Repository
public class RagMetadataRepository {

    private static final Logger log = LoggerFactory.getLogger(RagMetadataRepository.class);

    private final JdbcTemplate jdbcTemplate;

    public RagMetadataRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 当前生效版本信息 */
    public record ActiveVersion(Long documentId, Long versionId, int versionNo, String contentHash, List<String> chunkIds) {
    }

    /**
     * 查询指定租户/知识库/标题下当前生效（READY）的文档版本及其 chunkId 列表
     */
    public Optional<ActiveVersion> findActiveVersion(String tenantId, String kbId, String title) {
        List<ActiveVersion> rows = jdbcTemplate.query("""
                SELECT d.id AS document_id, v.id AS version_id, v.version_no, v.content_hash
                FROM kb_document d
                JOIN kb_document_version v ON d.current_version_id = v.id
                WHERE d.tenant_id = ? AND d.kb_id = ? AND d.title = ?
                  AND d.status = 'ACTIVE' AND v.status = 'READY'
                LIMIT 1
                """,
                (rs, rowNum) -> {
                    Long docId = rs.getLong("document_id");
                    Long verId = rs.getLong("version_id");
                    int verNo = rs.getInt("version_no");
                    String hash = rs.getString("content_hash");
                    List<String> chunkIds = jdbcTemplate.queryForList(
                            "SELECT id FROM kb_chunk WHERE version_id = ? ORDER BY chunk_index ASC",
                            String.class, verId);
                    return new ActiveVersion(docId, verId, verNo, hash, chunkIds);
                },
                tenantId, kbId, title);

        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /**
     * 按内容哈希查重：同一租户/知识库下是否已存在相同内容的有效文档（防止改名重复入库）
     */
    public Optional<RagDocumentInfo> findActiveByContentHash(String tenantId, String kbId, String contentHash) {
        List<RagDocumentInfo> rows = jdbcTemplate.query("""
                SELECT d.title, v.content_hash, v.chunk_count
                FROM kb_document d
                JOIN kb_document_version v ON d.current_version_id = v.id
                WHERE d.tenant_id = ? AND d.kb_id = ? AND v.content_hash = ?
                  AND d.status = 'ACTIVE' AND v.status = 'READY'
                LIMIT 1
                """,
                (rs, rowNum) -> new RagDocumentInfo(
                        rs.getString("title"),
                        rs.getString("content_hash"),
                        rs.getInt("chunk_count")),
                tenantId, kbId, contentHash);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    /**
     * 查询当前知识库中所有有效文档列表（直接从 PostgreSQL 读取，替代 Redis keys 扫描）
     */
    public List<RagDocumentInfo> listActiveDocuments(String tenantId, String kbId) {
        List<RagDocumentInfo> list = jdbcTemplate.query("""
                SELECT d.title, v.content_hash, v.chunk_count
                FROM kb_document d
                JOIN kb_document_version v ON d.current_version_id = v.id
                WHERE d.tenant_id = ? AND d.kb_id = ?
                  AND d.status = 'ACTIVE' AND v.status = 'READY'
                ORDER BY d.title ASC
                """,
                (rs, rowNum) -> new RagDocumentInfo(
                        rs.getString("title"),
                        rs.getString("content_hash"),
                        rs.getInt("chunk_count")),
                tenantId, kbId);
        log.info("[RAG_DB] 查询文档列表 tenant={} kb={} count={}", tenantId, kbId, list.size());
        return list;
    }

    /**
     * 查询所有版本化知识库文档列表（按独立字段 doc_version_tag 查询，不再借用 kb_id）
     */
    public List<RagVersionDocumentInfo> listVersionedDocuments(String tenantId) {
        List<RagVersionDocumentInfo> list = jdbcTemplate.query("""
                SELECT d.title, v.doc_version_tag AS version, v.content_hash, v.chunk_count
                FROM kb_document d
                JOIN kb_document_version v ON v.document_id = d.id
                WHERE d.tenant_id = ? AND v.doc_version_tag IS NOT NULL
                  AND d.status = 'ACTIVE' AND v.status = 'READY'
                ORDER BY d.title ASC, v.doc_version_tag ASC
                """,
                (rs, rowNum) -> new RagVersionDocumentInfo(
                        rs.getString("title"),
                        rs.getString("version"),
                        rs.getString("content_hash"),
                        rs.getInt("chunk_count")),
                tenantId);
        log.info("[RAG_DB] 查询版本化文档列表 tenant={} count={}", tenantId, list.size());
        return list;
    }

    /**
     * 按独立版本标签 doc_version_tag 查询当前生效版本（用于多版本共存，不借用 kb_id）
     */
    public Optional<ActiveVersion> findActiveVersionByTag(String tenantId, String kbId, String title, String docVersionTag) {
        List<ActiveVersion> list = jdbcTemplate.query("""
                SELECT d.id AS document_id, v.id AS version_id, v.version_no, v.content_hash
                FROM kb_document d
                JOIN kb_document_version v ON v.document_id = d.id
                WHERE d.tenant_id = ? AND d.kb_id = ? AND d.title = ? AND v.doc_version_tag = ?
                  AND d.status = 'ACTIVE' AND v.status = 'READY'
                ORDER BY v.version_no DESC
                LIMIT 1
                """,
                (rs, rowNum) -> {
                    long docId = rs.getLong("document_id");
                    long verId = rs.getLong("version_id");
                    int versionNo = rs.getInt("version_no");
                    String hash = rs.getString("content_hash");
                    List<String> chunkIds = jdbcTemplate.queryForList(
                            "SELECT id FROM kb_chunk WHERE version_id = ? ORDER BY chunk_index ASC",
                            String.class, verId);
                    return new ActiveVersion(docId, verId, versionNo, hash, chunkIds);
                },
                tenantId, kbId, title, docVersionTag);
        return list.stream().findFirst();
    }

    /**
     * 软删除指定版本标签的文档版本，并返回需要从 Milvus 删除的 chunkId 列表
     */
    @Transactional(rollbackFor = Exception.class)
    public List<String> softDeleteVersionedDocument(String tenantId, String kbId, String title, String docVersionTag) {
        ActiveVersion active = findActiveVersionByTag(tenantId, kbId, title, docVersionTag)
                .orElseThrow(() -> new IllegalArgumentException("版本化文档不存在：" + title + " (" + docVersionTag + ")"));

        jdbcTemplate.update(
                "UPDATE kb_document_version SET status = 'DELETED' WHERE id = ?",
                active.versionId());

        log.info("[RAG_DB] 软删除版本化文档成功 tenant={} kb={} title={} versionTag={} versionId={} chunks={}",
                tenantId, kbId, title, docVersionTag, active.versionId(),
                active.chunkIds() == null ? 0 : active.chunkIds().size());
        return active.chunkIds() == null ? List.of() : active.chunkIds();
    }

    /**
     * 混合检索第二路：在 PostgreSQL kb_chunk 表中按关键词做精确/模糊匹配（Ctrl+F 效果）
     * 解决纯向量检索对错误码、类名、专有名词召回不准的问题。
     */
    public List<Document> searchByKeywords(String tenantId, String kbId, List<String> keywords, int limit) {
        if (keywords == null || keywords.isEmpty()) {
            return List.of();
        }
        // 最多取前 5 个关键词，避免 SQL 过长
        List<String> used = keywords.stream().limit(5).toList();
        StringBuilder whereOr = new StringBuilder();
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        params.add(kbId);

        for (int i = 0; i < used.size(); i++) {
            if (i > 0) {
                whereOr.append(" OR ");
            }
            whereOr.append("c.text ILIKE ?");
            params.add("%" + used.get(i) + "%");
        }
        params.add(Math.max(1, limit));

        String sql = """
                SELECT c.id, d.title, c.section, c.text
                FROM kb_chunk c
                JOIN kb_document_version v ON c.version_id = v.id
                JOIN kb_document d ON d.current_version_id = v.id
                WHERE d.tenant_id = ? AND d.kb_id = ?
                  AND d.status = 'ACTIVE' AND v.status = 'READY'
                  AND (%s)
                LIMIT ?
                """.formatted(whereOr);

        List<Document> docs = jdbcTemplate.query(sql, (rs, rowNum) -> Document.builder()
                .id(rs.getString("id"))
                .text(rs.getString("text"))
                .metadata("title", rs.getString("title"))
                .metadata("section", rs.getString("section"))
                .score(0.5)
                .build(), params.toArray());

        log.info("[RAG_HYBRID] PostgreSQL 关键词召回 keywords={} hits={}", used, docs.size());
        return docs;
    }

    /**
     * 版本化混合检索第二路：在 PostgreSQL kb_chunk 表中按关键词 + doc_version_tag 精确/模糊匹配
     */
    public List<Document> searchByKeywordsVersioned(String tenantId, String kbId, String docVersionTag, List<String> keywords, int limit) {
        if (keywords == null || keywords.isEmpty()) {
            return List.of();
        }
        List<String> used = keywords.stream().limit(5).toList();
        StringBuilder whereOr = new StringBuilder();
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        params.add(kbId);
        params.add(docVersionTag);

        for (int i = 0; i < used.size(); i++) {
            if (i > 0) {
                whereOr.append(" OR ");
            }
            whereOr.append("c.text ILIKE ?");
            params.add("%" + used.get(i) + "%");
        }
        params.add(Math.max(1, limit));

        String sql = """
                SELECT c.id, d.title, c.section, c.text
                FROM kb_chunk c
                JOIN kb_document_version v ON c.version_id = v.id
                JOIN kb_document d ON v.document_id = d.id
                WHERE d.tenant_id = ? AND d.kb_id = ? AND v.doc_version_tag = ?
                  AND d.status = 'ACTIVE' AND v.status = 'READY'
                  AND (%s)
                LIMIT ?
                """.formatted(whereOr);

        List<Document> docs = jdbcTemplate.query(sql, (rs, rowNum) -> Document.builder()
                .id(rs.getString("id"))
                .text(rs.getString("text"))
                .metadata("title", rs.getString("title"))
                .metadata("section", rs.getString("section"))
                .metadata("version", docVersionTag)
                .score(0.5)
                .build(), params.toArray());

        log.info("[RAG_HYBRID_VERSION] PostgreSQL 版本关键词召回 version={} keywords={} hits={}",
                docVersionTag, used, docs.size());
        return docs;
    }

    /**
     * 软删除文档与当前生效版本，并返回需要从 Milvus 删除的 chunkId 列表（同事务保证原子性）
     */
    @Transactional(rollbackFor = Exception.class)
    public List<String> softDeleteDocument(String tenantId, String kbId, String title) {
        ActiveVersion active = findActiveVersion(tenantId, kbId, title)
                .orElseThrow(() -> new IllegalArgumentException("文档不存在：" + title));

        jdbcTemplate.update(
                "UPDATE kb_document SET status = 'DELETED', updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                active.documentId());
        jdbcTemplate.update(
                "UPDATE kb_document_version SET status = 'DELETED' WHERE id = ?",
                active.versionId());

        log.info("[RAG_DB] 软删除文档成功 tenant={} kb={} title={} documentId={} versionId={} chunks={}",
                tenantId, kbId, title, active.documentId(), active.versionId(),
                active.chunkIds() == null ? 0 : active.chunkIds().size());
        return active.chunkIds() == null ? List.of() : active.chunkIds();
    }

    /**
     * 获取或创建 kb_document 主记录
     */
    public Long getOrCreateDocument(String tenantId, String kbId, String title) {
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT id FROM kb_document WHERE tenant_id = ? AND kb_id = ? AND title = ? "
                        + "ORDER BY CASE WHEN status = 'ACTIVE' THEN 0 ELSE 1 END, id LIMIT 1",
                Long.class, tenantId, kbId, title);
        if (!ids.isEmpty()) {
            return ids.get(0);
        }

        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO kb_document (tenant_id, kb_id, title, filename, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, tenantId);
            ps.setString(2, kbId);
            ps.setString(3, title);
            ps.setString(4, title);
            return ps;
        }, keyHolder);

        Long docId = extractId(keyHolder);
        log.info("[RAG_DB] 新增文档记录 documentId={} tenant={} kb={} title={}", docId, tenantId, kbId, title);
        return docId;
    }

    /**
     * 创建新的文档版本（初始状态为 PENDING）
     */
    public Long createVersion(Long documentId, String contentHash, int chunkCount) {
        return createVersion(documentId, contentHash, chunkCount, null);
    }

    /**
     * 创建新的文档版本（支持独立业务版本标签 doc_version_tag）
     */
    public Long createVersion(Long documentId, String contentHash, int chunkCount, String docVersionTag) {
        Integer maxVer = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(version_no), 0) FROM kb_document_version WHERE document_id = ?",
                Integer.class, documentId);
        int nextVer = (maxVer == null ? 0 : maxVer) + 1;

        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO kb_document_version (document_id, version_no, doc_version_tag, content_hash, content_type, status, chunk_count) VALUES (?, ?, ?, ?, 'markdown', 'PENDING', ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, documentId);
            ps.setInt(2, nextVer);
            ps.setString(3, docVersionTag);
            ps.setString(4, contentHash);
            ps.setInt(5, chunkCount);
            return ps;
        }, keyHolder);

        Long versionId = extractId(keyHolder);
        log.info("[RAG_DB] 新增文档版本 documentId={} versionId={} versionNo={} versionTag={} chunks={}",
                documentId, versionId, nextVer, docVersionTag, chunkCount);
        return versionId;
    }

    /**
     * 批量保存切片元数据到 kb_chunk
     */
    public void saveChunks(Long versionId, List<Document> docs) {
        for (int i = 0; i < docs.size(); i++) {
            Document doc = docs.get(i);
            String text = doc.getText() == null ? "" : doc.getText();
            String section = String.valueOf(doc.getMetadata().getOrDefault("section", "正文"));
            String chunkHash = sha256(text);
            jdbcTemplate.update("""
                    INSERT INTO kb_chunk (id, version_id, chunk_index, section, content_hash, text, token_count)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (id) DO UPDATE SET
                        version_id = EXCLUDED.version_id,
                        chunk_index = EXCLUDED.chunk_index,
                        section = EXCLUDED.section,
                        content_hash = EXCLUDED.content_hash,
                        text = EXCLUDED.text
                    """,
                    doc.getId(), versionId, i, section, chunkHash, text, text.length());
        }
        log.info("[RAG_DB] 保存切片元数据完成 versionId={} count={}", versionId, docs.size());
    }

    /**
     * 原子激活新版本：更新版本状态为 READY，并切换 kb_document.current_version_id（同事务保证原子性）
     */
    @Transactional(rollbackFor = Exception.class)
    public void activateVersion(Long documentId, Long versionId) {
        jdbcTemplate.update(
                "UPDATE kb_document_version SET status = 'READY', ready_at = CURRENT_TIMESTAMP WHERE id = ?",
                versionId);
        jdbcTemplate.update(
                "UPDATE kb_document SET status = 'ACTIVE', current_version_id = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                versionId, documentId);
        log.info("[RAG_DB] 激活新版本成功 documentId={} currentVersionId={}", documentId, versionId);
    }

    /**
     * 异步入库任务幂等领取：
     * - 任务不存在：创建 PENDING 任务，shouldSubmit=true；
     * - 任务已存在且状态非 FAILED（PENDING/PROCESSING/READY）：直接复用，shouldSubmit=false，避免重复提交后台任务；
     * - 任务已存在且状态为 FAILED：原子重置为 PENDING（清空 error_message、保留 retry_count），shouldSubmit=true，允许重试。
     */
    public AsyncJobClaim createOrClaimAsyncJob(String tenantId, String kbId, String idempotencyKey) {
        int inserted = jdbcTemplate.update("""
                INSERT INTO ingestion_job (tenant_id, kb_id, status, idempotency_key)
                VALUES (?, ?, 'PENDING', ?)
                ON CONFLICT (idempotency_key) DO NOTHING
                """, tenantId, kbId, idempotencyKey);

        IngestionJobInfo job = findJobByIdempotencyKey(idempotencyKey)
                .orElseThrow(() -> new IllegalStateException("创建异步入库任务失败: " + idempotencyKey));

        if (inserted > 0) {
            log.info("[RAG_JOB] 创建异步入库任务 jobId={} status=PENDING key={}",
                    job.id(), idempotencyKey);
            return new AsyncJobClaim(job, true);
        }

        if ("FAILED".equalsIgnoreCase(job.status())) {
            int reset = jdbcTemplate.update("""
                    UPDATE ingestion_job
                    SET status = 'PENDING',
                        error_message = NULL,
                        updated_at = CURRENT_TIMESTAMP
                    WHERE idempotency_key = ? AND status = 'FAILED'
                    """, idempotencyKey);
            if (reset > 0) {
                IngestionJobInfo resetJob = findJobByIdempotencyKey(idempotencyKey).orElse(job);
                log.info("[RAG_JOB] 失败任务重新入队 jobId={} retryCount={} key={}",
                        resetJob.id(), resetJob.retryCount(), idempotencyKey);
                return new AsyncJobClaim(resetJob, true);
            }
        }

        log.info("[RAG_JOB] 命中幂等任务 jobId={} status={} key={}",
                job.id(), job.status(), idempotencyKey);
        return new AsyncJobClaim(job, false);
    }

    /** 异步入库任务领取结果：job 为当前任务快照，shouldSubmit 表示本次调用是否需要提交后台线程池执行 */
    public record AsyncJobClaim(IngestionJobInfo job, boolean shouldSubmit) {
    }

    /**
     * 按任务 ID 更新状态、重试次数及错误信息
     */
    public void updateJobStatus(Long jobId, Long documentId, Long versionId,
                                String status, int retryDelta, String errorMessage) {
        jdbcTemplate.update("""
                UPDATE ingestion_job
                SET document_id = COALESCE(?, document_id),
                    version_id = COALESCE(?, version_id),
                    status = ?,
                    retry_count = retry_count + ?,
                    error_message = ?,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = ?
                """, documentId, versionId, status, retryDelta, errorMessage, jobId);
    }

    /**
     * 按 ID 查询单个入库任务
     */
    public Optional<IngestionJobInfo> findJobById(Long jobId) {
        List<IngestionJobInfo> list = jdbcTemplate.query("""
                SELECT id, tenant_id, kb_id, document_id, version_id, status,
                       retry_count, idempotency_key, error_message, created_at, updated_at
                FROM ingestion_job
                WHERE id = ?
                """,
                (rs, rowNum) -> new IngestionJobInfo(
                        rs.getLong("id"),
                        rs.getString("tenant_id"),
                        rs.getString("kb_id"),
                        rs.getObject("document_id", Long.class),
                        rs.getObject("version_id", Long.class),
                        rs.getString("status"),
                        rs.getInt("retry_count"),
                        rs.getString("idempotency_key"),
                        rs.getString("error_message"),
                        rs.getTimestamp("created_at").toLocalDateTime(),
                        rs.getTimestamp("updated_at").toLocalDateTime()
                ), jobId);
        return list.stream().findFirst();
    }

    /**
     * 按幂等键查询单个入库任务
     */
    public Optional<IngestionJobInfo> findJobByIdempotencyKey(String idempotencyKey) {
        List<IngestionJobInfo> list = jdbcTemplate.query("""
                SELECT id, tenant_id, kb_id, document_id, version_id, status,
                       retry_count, idempotency_key, error_message, created_at, updated_at
                FROM ingestion_job
                WHERE idempotency_key = ?
                """,
                (rs, rowNum) -> new IngestionJobInfo(
                        rs.getLong("id"),
                        rs.getString("tenant_id"),
                        rs.getString("kb_id"),
                        rs.getObject("document_id", Long.class),
                        rs.getObject("version_id", Long.class),
                        rs.getString("status"),
                        rs.getInt("retry_count"),
                        rs.getString("idempotency_key"),
                        rs.getString("error_message"),
                        rs.getTimestamp("created_at").toLocalDateTime(),
                        rs.getTimestamp("updated_at").toLocalDateTime()
                ), idempotencyKey);
        return list.stream().findFirst();
    }

    /**
     * 查询最近的入库任务列表
     */
    public List<IngestionJobInfo> listJobs(int limit) {
        return jdbcTemplate.query("""
                SELECT id, tenant_id, kb_id, document_id, version_id, status,
                       retry_count, idempotency_key, error_message, created_at, updated_at
                FROM ingestion_job
                ORDER BY id DESC
                LIMIT ?
                """,
                (rs, rowNum) -> new IngestionJobInfo(
                        rs.getLong("id"),
                        rs.getString("tenant_id"),
                        rs.getString("kb_id"),
                        rs.getObject("document_id", Long.class),
                        rs.getObject("version_id", Long.class),
                        rs.getString("status"),
                        rs.getInt("retry_count"),
                        rs.getString("idempotency_key"),
                        rs.getString("error_message"),
                        rs.getTimestamp("created_at").toLocalDateTime(),
                        rs.getTimestamp("updated_at").toLocalDateTime()
                ), Math.max(1, Math.min(limit, 100)));
    }

    /**
     * 保存用户反馈（赞/踩 + 原因）
     */
    public void saveFeedback(String question, String answer, String rating, String reason, String traceId) {
        jdbcTemplate.update("""
                INSERT INTO rag_feedback (question, answer, rating, reason, trace_id)
                VALUES (?, ?, ?, ?, ?)
                """, question, answer, rating, reason, traceId);
        log.info("[RAG_FEEDBACK] 保存用户反馈 rating={} traceId={}", rating, traceId);
    }

    /**
     * 查询点踩 Bad Case 列表（用于复盘与扩充评估集）
     */
    public List<RagFeedbackInfo> listBadCases(int limit) {
        return jdbcTemplate.query("""
                SELECT id, question, answer, rating, reason, trace_id, created_at
                FROM rag_feedback
                WHERE rating = 'DOWN'
                ORDER BY id DESC
                LIMIT ?
                """,
                (rs, rowNum) -> new RagFeedbackInfo(
                        rs.getLong("id"),
                        rs.getString("question"),
                        rs.getString("answer"),
                        rs.getString("rating"),
                        rs.getString("reason"),
                        rs.getString("trace_id"),
                        rs.getTimestamp("created_at").toLocalDateTime()
                ), Math.max(1, Math.min(limit, 100)));
    }

    /**
     * 记录入库任务（支持幂等与失败追踪）
     */
    public void recordJob(String tenantId, String kbId, Long documentId, Long versionId,
                          String idempotencyKey, String status, String errorMessage) {
        jdbcTemplate.update("""
                INSERT INTO ingestion_job (tenant_id, kb_id, document_id, version_id, status, idempotency_key, error_message)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (idempotency_key) DO UPDATE SET
                    status = EXCLUDED.status,
                    document_id = EXCLUDED.document_id,
                    version_id = EXCLUDED.version_id,
                    error_message = EXCLUDED.error_message,
                    updated_at = CURRENT_TIMESTAMP
                """,
                tenantId, kbId, documentId, versionId, status, idempotencyKey, errorMessage);
        log.info("[RAG_DB] 记录入库任务 idempotencyKey={} status={}", idempotencyKey, status);
    }

    private Long extractId(KeyHolder keyHolder) {
        if (keyHolder.getKeys() != null && keyHolder.getKeys().get("id") instanceof Number num) {
            return num.longValue();
        }
        Number key = keyHolder.getKey();
        return key == null ? null : key.longValue();
    }

    private String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((input == null ? "" : input).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
