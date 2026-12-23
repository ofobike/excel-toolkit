package com.toolkit.excel.langchain4j.service.rag;

import com.toolkit.excel.langchain4j.dto.response.Lc4jRagDeleteResult;
import com.toolkit.excel.langchain4j.dto.response.Lc4jRagDocumentInfo;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * LangChain4j RAG 文档管理：文档列表 + 按文件名精确删除。
 *
 * <p>删除规则：</p>
 * <ul>
 *     <li>title 为精确匹配（=），不做模糊/前缀删除；</li>
 *     <li>version 可选：传入时只删除该版本；不传时删除该文件名下所有版本；</li>
 *     <li>PostgreSQL 事实表软删版本/文档，并在同一事务中删除 kb_chunk_embedding 向量；</li>
 *     <li>与入库共用 title 级 Redisson 锁，避免删除和上传并发冲突。</li>
 * </ul>
 */
@Service
public class Lc4jRagDocumentService {

    private static final Logger log = LoggerFactory.getLogger(Lc4jRagDocumentService.class);

    /** 当前学习模块暂用默认租户/知识库；线上应从登录上下文或知识库配置中获取 */
    private static final String TENANT_ID = "default";
    private static final String KB_ID = "default";

    private static final int MAX_TITLE_LENGTH = 255;
    private static final Pattern VERSION_PATTERN = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    private final JdbcTemplate jdbcTemplate;
    private final RedissonClient redissonClient;
    private final TransactionTemplate transactionTemplate;

    public Lc4jRagDocumentService(JdbcTemplate jdbcTemplate,
                                  RedissonClient redissonClient,
                                  PlatformTransactionManager transactionManager) {
        this.jdbcTemplate = jdbcTemplate;
        this.redissonClient = redissonClient;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * 查询文档列表：只返回 ACTIVE 文档下 READY 的版本；version 可选，传入时只返回该版本。
     */
    public List<Lc4jRagDocumentInfo> listDocuments(String version) {
        long start = System.currentTimeMillis();
        String safeVersion = normalizeOptionalVersion(version);
        log.info("[LC4J_RAG_DOC_LIST] start version={}", safeVersion);

        String sql = """
                SELECT d.title,
                       COALESCE(v.doc_version_tag, 'default') AS version,
                       v.content_hash,
                       v.chunk_count
                  FROM kb_document d
                  JOIN kb_document_version v ON v.document_id = d.id
                 WHERE d.tenant_id = ?
                   AND d.kb_id = ?
                   AND d.status = 'ACTIVE'
                   AND v.status = 'READY'
                   %s
                 ORDER BY d.title ASC, COALESCE(v.doc_version_tag, 'default') ASC, v.version_no DESC
                """.formatted(safeVersion == null ? "" : "AND COALESCE(v.doc_version_tag, 'default') = ?");

        Object[] args = safeVersion == null
                ? new Object[]{TENANT_ID, KB_ID}
                : new Object[]{TENANT_ID, KB_ID, safeVersion};

        List<Lc4jRagDocumentInfo> documents = jdbcTemplate.query(sql, (rs, rowNum) -> new Lc4jRagDocumentInfo(
                rs.getString("title"),
                rs.getString("version"),
                rs.getString("content_hash"),
                rs.getInt("chunk_count")
        ), args);

        log.info("[LC4J_RAG_DOC_LIST] done version={} documents={} cost={}ms",
                safeVersion, documents.size(), System.currentTimeMillis() - start);
        return documents;
    }

    /**
     * 按文件名精确删除文档。
     *
     * @param title   文件名/title，必填，精确匹配
     * @param version 版本号，可选；为空时删除该文件名下所有版本
     */
    public Lc4jRagDeleteResult deleteDocument(String title, String version) {
        long start = System.currentTimeMillis();
        String safeTitle = normalizeTitle(title);
        String safeVersion = normalizeOptionalVersion(version);

        String lockKey = "lc4j:lock:rag:title:" + TENANT_ID + ":" + KB_ID + ":"
                + sha256(safeTitle).substring(0, 24);
        RLock titleLock = redissonClient.getLock(lockKey);
        boolean locked = false;

        log.info("[LC4J_RAG_DOC_DELETE] start title={} version={}", safeTitle, safeVersion);
        try {
            locked = titleLock.tryLock(3, -1, TimeUnit.SECONDS);
            if (!locked) {
                log.warn("[LC4J_RAG_DOC_DELETE] lock timeout title={} version={}", safeTitle, safeVersion);
                throw new IllegalStateException("该文档正在入库或删除中，请稍后再试");
            }

            List<VersionRow> versions = findTargetVersions(safeTitle, safeVersion);
            List<Long> versionIds = versions.stream().map(VersionRow::id).toList();
            List<Long> documentIds = versions.stream().map(VersionRow::documentId).distinct().toList();
            List<String> embeddingIds = findEmbeddingIds(safeTitle, safeVersion, versionIds);

            // 没有事实版本，也没有向量（例如历史 demo 数据）时视为文档不存在
            if (versions.isEmpty() && embeddingIds.isEmpty()) {
                log.warn("[LC4J_RAG_DOC_DELETE] not_found title={} version={}", safeTitle, safeVersion);
                throw new IllegalArgumentException("文档不存在：" + safeTitle);
            }

            Integer deletedVersions = transactionTemplate.execute(status -> {
                int versionCount = 0;

                // 1. 软删除目标版本
                if (!versionIds.isEmpty()) {
                    String placeholders = versionIds.stream().map(v -> "?").collect(Collectors.joining(","));
                    versionCount = jdbcTemplate.update(
                            "UPDATE kb_document_version SET status = 'DELETED' WHERE id IN (" + placeholders + ")",
                            versionIds.toArray());
                }

                // 2. 更新文档主表状态与当前生效版本
                if (safeVersion == null) {
                    // 按文件名删除：该文件名下所有版本都删，文档置为 DELETED
                    for (Long documentId : documentIds) {
                        jdbcTemplate.update("""
                                UPDATE kb_document
                                   SET status = 'DELETED',
                                       current_version_id = NULL,
                                       updated_at = CURRENT_TIMESTAMP
                                 WHERE id = ?
                                   AND tenant_id = ?
                                   AND kb_id = ?
                                """, documentId, TENANT_ID, KB_ID);
                    }
                } else if (!documentIds.isEmpty()) {
                    // 按 title + version 删除：若还有其它 READY 版本，则切换到最新 READY；否则文档置 DELETED
                    for (Long documentId : documentIds) {
                        List<Long> remaining = jdbcTemplate.queryForList("""
                                SELECT id
                                  FROM kb_document_version
                                 WHERE document_id = ?
                                   AND status = 'READY'
                                 ORDER BY version_no DESC
                                 LIMIT 1
                                """, Long.class, documentId);
                        if (remaining.isEmpty()) {
                            jdbcTemplate.update("""
                                    UPDATE kb_document
                                       SET status = 'DELETED',
                                           current_version_id = NULL,
                                           updated_at = CURRENT_TIMESTAMP
                                     WHERE id = ?
                                    """, documentId);
                        } else {
                            jdbcTemplate.update("""
                                    UPDATE kb_document
                                       SET status = 'ACTIVE',
                                           current_version_id = ?,
                                           updated_at = CURRENT_TIMESTAMP
                                     WHERE id = ?
                                    """, remaining.get(0), documentId);
                        }
                    }
                }

                // 3. 同一事务删除向量，避免元数据已删但向量仍可检索
                if (!embeddingIds.isEmpty()) {
                    jdbcTemplate.batchUpdate(
                            "DELETE FROM kb_chunk_embedding WHERE embedding_id = ?::uuid",
                            embeddingIds,
                            200,
                            (ps, embeddingId) -> ps.setString(1, embeddingId));
                }
                return versionCount;
            });

            int deletedVersionCount = deletedVersions == null ? 0 : deletedVersions;
            log.info("[LC4J_RAG_DOC_DELETE] done title={} version={} deletedVersions={} deletedVectors={} cost={}ms",
                    safeTitle, safeVersion, deletedVersionCount, embeddingIds.size(),
                    System.currentTimeMillis() - start);
            return new Lc4jRagDeleteResult(safeTitle, safeVersion, deletedVersionCount, embeddingIds.size());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("获取删除锁被中断", e);
        } finally {
            if (locked && titleLock.isHeldByCurrentThread()) {
                titleLock.unlock();
            }
        }
    }

    /** 查询该精确 title 下的目标版本；version 为空时返回所有版本 */
    private List<VersionRow> findTargetVersions(String title, String version) {
        String sql = """
                SELECT v.id,
                       v.document_id,
                       COALESCE(v.doc_version_tag, 'default') AS version,
                       v.status
                  FROM kb_document d
                  JOIN kb_document_version v ON v.document_id = d.id
                 WHERE d.tenant_id = ?
                   AND d.kb_id = ?
                   AND d.title = ?
                   AND d.status = 'ACTIVE'
                   %s
                 ORDER BY v.version_no DESC
                """.formatted(version == null ? "" : "AND COALESCE(v.doc_version_tag, 'default') = ?");

        Object[] args = version == null
                ? new Object[]{TENANT_ID, KB_ID, title}
                : new Object[]{TENANT_ID, KB_ID, title, version};

        return jdbcTemplate.query(sql, (rs, rowNum) -> new VersionRow(
                rs.getLong("id"),
                rs.getLong("document_id"),
                rs.getString("version"),
                rs.getString("status")
        ), args);
    }

    /**
     * 收集需要删除的向量 ID：
     * 1. 通过版本/切片关联（新数据）；
     * 2. 通过 metadata.title / metadata.version 精确匹配（兼容历史 demo 数据）。
     */
    private List<String> findEmbeddingIds(String title, String version, List<Long> versionIds) {
        Set<String> ids = new LinkedHashSet<>();

        if (!versionIds.isEmpty()) {
            String placeholders = versionIds.stream().map(v -> "?").collect(Collectors.joining(","));
            List<String> linked = jdbcTemplate.queryForList("""
                    SELECT embedding_id::text
                      FROM kb_chunk_embedding
                     WHERE version_id IN (%s)
                        OR chunk_id IN (SELECT id FROM kb_chunk WHERE version_id IN (%s))
                    """.formatted(placeholders, placeholders),
                    String.class,
                    concat(versionIds, versionIds));
            ids.addAll(linked);
        }

        if (version == null) {
            ids.addAll(jdbcTemplate.queryForList("""
                    SELECT embedding_id::text
                      FROM kb_chunk_embedding
                     WHERE metadata->>'title' = ?
                    """, String.class, title));
        } else {
            ids.addAll(jdbcTemplate.queryForList("""
                    SELECT embedding_id::text
                      FROM kb_chunk_embedding
                     WHERE metadata->>'title' = ?
                       AND metadata->>'version' = ?
                    """, String.class, title, version));
        }

        return new ArrayList<>(ids);
    }

    private Object[] concat(List<Long> a, List<Long> b) {
        List<Object> all = new ArrayList<>(a.size() + b.size());
        all.addAll(a);
        all.addAll(b);
        return all.toArray();
    }

    private String normalizeTitle(String title) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("title 不能为空");
        }
        String safeTitle = title.trim();
        if (safeTitle.length() > MAX_TITLE_LENGTH) {
            throw new IllegalArgumentException("title 长度不能超过 " + MAX_TITLE_LENGTH);
        }
        return safeTitle;
    }

    private String normalizeOptionalVersion(String version) {
        if (version == null || version.isBlank()) {
            return null;
        }
        String safeVersion = version.trim();
        if (!VERSION_PATTERN.matcher(safeVersion).matches()) {
            throw new IllegalArgumentException("version 只允许字母、数字、点、下划线、短横线，长度 1-64");
        }
        return safeVersion;
    }

    private String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private record VersionRow(Long id, Long documentId, String version, String status) {
    }
}
