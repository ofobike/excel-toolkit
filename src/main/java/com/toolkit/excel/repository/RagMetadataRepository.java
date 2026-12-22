package com.toolkit.excel.repository;

import com.toolkit.excel.ai.dto.response.RagDocumentInfo;
import com.toolkit.excel.ai.dto.response.RagVersionDocumentInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.PreparedStatement;
import java.sql.Statement;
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
     * 查询所有版本化知识库文档列表（kb_id 存版本号，排除默认知识库 'default'）
     */
    public List<RagVersionDocumentInfo> listVersionedDocuments(String tenantId) {
        List<RagVersionDocumentInfo> list = jdbcTemplate.query("""
                SELECT d.title, d.kb_id AS version, v.content_hash, v.chunk_count
                FROM kb_document d
                JOIN kb_document_version v ON d.current_version_id = v.id
                WHERE d.tenant_id = ? AND d.kb_id <> 'default'
                  AND d.status = 'ACTIVE' AND v.status = 'READY'
                ORDER BY d.kb_id ASC, d.title ASC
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
     * 获取或创建 kb_document 主记录
     */
    public Long getOrCreateDocument(String tenantId, String kbId, String title) {
        List<Long> ids = jdbcTemplate.queryForList(
                "SELECT id FROM kb_document WHERE tenant_id = ? AND kb_id = ? AND title = ? LIMIT 1",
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
        Integer maxVer = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(version_no), 0) FROM kb_document_version WHERE document_id = ?",
                Integer.class, documentId);
        int nextVer = (maxVer == null ? 0 : maxVer) + 1;

        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO kb_document_version (document_id, version_no, content_hash, content_type, status, chunk_count) VALUES (?, ?, ?, 'markdown', 'PENDING', ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, documentId);
            ps.setInt(2, nextVer);
            ps.setString(3, contentHash);
            ps.setInt(4, chunkCount);
            return ps;
        }, keyHolder);

        Long versionId = extractId(keyHolder);
        log.info("[RAG_DB] 新增文档版本 documentId={} versionId={} versionNo={} chunks={}",
                documentId, versionId, nextVer, chunkCount);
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
     * 原子激活新版本：更新版本状态为 READY，并切换 kb_document.current_version_id
     */
    public void activateVersion(Long documentId, Long versionId) {
        jdbcTemplate.update(
                "UPDATE kb_document_version SET status = 'READY', ready_at = CURRENT_TIMESTAMP WHERE id = ?",
                versionId);
        jdbcTemplate.update(
                "UPDATE kb_document SET current_version_id = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                versionId, documentId);
        log.info("[RAG_DB] 激活新版本成功 documentId={} currentVersionId={}", documentId, versionId);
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
