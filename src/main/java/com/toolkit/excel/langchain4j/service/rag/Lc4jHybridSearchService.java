package com.toolkit.excel.langchain4j.service.rag;

import com.toolkit.excel.langchain4j.config.Lc4jRagProperties;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.EmbeddingSearchRequest;
import dev.langchain4j.store.embedding.EmbeddingSearchResult;
import dev.langchain4j.store.embedding.EmbeddingStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static dev.langchain4j.store.embedding.filter.MetadataFilterBuilder.metadataKey;

/**
 * LangChain4j RAG 混合检索第一道闸：
 * 1. 向量检索：pgvector 语义召回（按版本 metadata 过滤）；
 * 2. 关键词检索：PostgreSQL kb_chunk 表 ILIKE 召回，解决错误码、类名、专有名词、版本标记等纯向量不稳定问题；
 * 3. 融合：0.7 * 向量分 + 0.3 * 关键词分；
 * 4. 按 chunkId/文本去重合并，输出给 rerank 精排。
 *
 * <p>注意：关键词检索只查 LangChain4j 已写入 kb_chunk_embedding 的切片，避免把 Spring AI 侧
 * Milvus 文档误混入 LangChain4j pgvector 检索链路。</p>
 */
@Service
public class Lc4jHybridSearchService {

    private static final Logger log = LoggerFactory.getLogger(Lc4jHybridSearchService.class);

    private static final String TENANT_ID = "default";
    private static final String KB_ID = "default";

    private static final Pattern ZH = Pattern.compile("[\\u4e00-\\u9fa5]{2,}");
    /** 英文单词、错误码、类名、版本标记等：保留字母、数字、下划线、点、短横线 */
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_.-]{3,}");
    private static final int MAX_KEYWORD_TERMS = 8;
    private static final Set<String> STOP_TERMS = Set.of(
            "什么", "怎么", "如何", "是否", "可以", "一下", "请问", "为什么", "哪些", "多少",
            "的是", "是什", "这个", "那个", "有没", "没有", "以及", "时候", "进行", "使用"
    );

    private final EmbeddingStore<TextSegment> embeddingStore;
    private final JdbcTemplate jdbcTemplate;
    private final Lc4jRagProperties properties;

    public Lc4jHybridSearchService(
            @Qualifier("lc4jEmbeddingStore") EmbeddingStore<TextSegment> embeddingStore,
            JdbcTemplate jdbcTemplate,
            Lc4jRagProperties properties) {
        this.embeddingStore = embeddingStore;
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
    }

    /**
     * 执行混合粗筛。
     *
     * @param retrievalQuery 查询改写后的检索 query
     * @param queryEmbedding 已经算好的 query 向量
     * @param safeVersion    已校验的版本号；null 表示不按版本过滤
     * @param candidateK     第一道闸候选数量
     * @param minScore       向量检索最小相似度
     */
    public HybridSearchResult search(
            String retrievalQuery,
            Embedding queryEmbedding,
            String safeVersion,
            int candidateK,
            double minScore) {
        long start = System.currentTimeMillis();
        int safeCandidateK = Math.max(1, candidateK);

        long vectorStart = System.currentTimeMillis();
        List<EmbeddingMatch<TextSegment>> vectorMatches = searchVector(
                queryEmbedding, safeVersion, safeCandidateK, minScore);
        long vectorCost = System.currentTimeMillis() - vectorStart;

        long keywordStart = System.currentTimeMillis();
        List<KeywordHit> keywordHits = properties.isHybridEnabled()
                ? searchKeywords(retrievalQuery, safeVersion,
                Math.max(safeCandidateK, Math.max(1, properties.getKeywordTopK())))
                : List.of();
        long keywordCost = System.currentTimeMillis() - keywordStart;

        List<EmbeddingMatch<TextSegment>> merged = mergeAndFuse(vectorMatches, keywordHits, safeCandidateK);

        log.info("[LC4J_HYBRID] 混合粗筛 检索查询={} 版本={} 版本过滤={} hybrid={} 向量命中={} 关键词命中={} 合并后={} 向量耗时={}ms 关键词耗时={}ms 总耗时={}ms",
                abbreviate(retrievalQuery, 80), safeVersion,
                safeVersion == null ? "ALL_VERSIONS" : "EXACT",
                properties.isHybridEnabled(), vectorMatches.size(), keywordHits.size(), merged.size(),
                vectorCost, keywordCost, System.currentTimeMillis() - start);
        if (!merged.isEmpty()) {
            log.info("[LC4J_HYBRID] 融合后候选={} 分数={}",
                    merged.size(),
                    merged.stream().map(match -> String.format("%.4f", match.score())).toList());
        }
        return new HybridSearchResult(merged, vectorMatches.size(), keywordHits.size());
    }

    /** 向量检索：版本 metadata filter + 二次过滤 + 去重 */
    private List<EmbeddingMatch<TextSegment>> searchVector(
            Embedding queryEmbedding,
            String safeVersion,
            int candidateK,
            double minScore) {
        EmbeddingSearchRequest.EmbeddingSearchRequestBuilder requestBuilder = EmbeddingSearchRequest.builder()
                .queryEmbedding(queryEmbedding)
                .maxResults(candidateK)
                .minScore(minScore);
        if (safeVersion != null) {
            requestBuilder.filter(metadataKey("version").isEqualTo(safeVersion));
        }

        EmbeddingSearchResult<TextSegment> searchResult = embeddingStore.search(requestBuilder.build());
        List<EmbeddingMatch<TextSegment>> matches = new ArrayList<>(searchResult.matches());

        // 防御性二次过滤：即使底层 VectorStore 未正确执行 filter，也绝不放行其它版本
        if (safeVersion != null) {
            int before = matches.size();
            matches.removeIf(match -> match == null
                    || match.embedded() == null
                    || !safeVersion.equals(match.embedded().metadata().getString("version")));
            if (matches.size() != before) {
                log.warn("[LC4J_HYBRID] 版本二次过滤 版本={} 丢弃={}",
                        safeVersion, before - matches.size());
            }
        }

        // 向量路内部先去重，避免同文本重复进入融合阶段
        Map<String, EmbeddingMatch<TextSegment>> distinct = new LinkedHashMap<>();
        for (EmbeddingMatch<TextSegment> match : matches) {
            if (match == null || match.embedded() == null) {
                continue;
            }
            String key = candidateKey(match.embedded());
            if (StringUtils.hasText(key)) {
                distinct.putIfAbsent(key, match);
            }
        }
        return new ArrayList<>(distinct.values());
    }

    /** PostgreSQL 关键词检索：ILIKE 匹配 kb_chunk.text，限制在 ACTIVE 文档的 READY 版本 */
    private List<KeywordHit> searchKeywords(String retrievalQuery, String safeVersion, int limit) {
        List<String> terms = extractTerms(retrievalQuery);
        if (terms.isEmpty()) {
            log.debug("[LC4J_HYBRID] 无关键词，跳过 PostgreSQL 关键词检索 query={}", abbreviate(retrievalQuery, 80));
            return List.of();
        }

        List<Object> params = new ArrayList<>();
        params.add(TENANT_ID);
        params.add(KB_ID);

        StringBuilder sql = new StringBuilder("""
                SELECT c.id AS chunk_id,
                       c.chunk_index,
                       c.content_hash,
                       c.text,
                       d.title,
                       v.doc_version_tag
                  FROM kb_chunk c
                  JOIN kb_document_version v ON c.version_id = v.id
                  JOIN kb_document d ON v.document_id = d.id
                 WHERE d.tenant_id = ?
                   AND d.kb_id = ?
                   AND d.status = 'ACTIVE'
                   AND v.status = 'READY'
                   AND EXISTS (
                       SELECT 1 FROM kb_chunk_embedding e
                        WHERE e.chunk_id = c.id
                   )
                """);
        if (safeVersion != null) {
            sql.append(" AND v.doc_version_tag = ? ");
            params.add(safeVersion);
        }
        sql.append(" AND (");
        for (int i = 0; i < terms.size(); i++) {
            if (i > 0) {
                sql.append(" OR ");
            }
            sql.append("c.text ILIKE ?");
            params.add("%" + terms.get(i) + "%");
        }
        sql.append(") LIMIT ?");
        params.add(Math.max(1, limit));

        List<KeywordHit> hits = jdbcTemplate.query(sql.toString(), (rs, rowNum) -> {
            String chunkId = rs.getString("chunk_id");
            String text = rs.getString("text");
            String title = rs.getString("title");
            String version = rs.getString("doc_version_tag");
            int chunkIndex = rs.getInt("chunk_index");
            String contentHash = rs.getString("content_hash");

            int matched = 0;
            String lower = text == null ? "" : text.toLowerCase();
            for (String term : terms) {
                if (lower.contains(term.toLowerCase())) {
                    matched++;
                }
            }
            double score = terms.isEmpty() ? 0.0 : (double) matched / terms.size();

            Metadata metadata = new Metadata();
            if (title != null) metadata.put("title", title);
            if (version != null) metadata.put("version", version);
            metadata.put("chunkIndex", String.valueOf(chunkIndex));
            if (chunkId != null) metadata.put("chunkId", chunkId);
            if (contentHash != null) metadata.put("contentHash", contentHash);
            TextSegment segment = TextSegment.from(text == null ? "" : text, metadata);
            return new KeywordHit(chunkId, segment, score, matched);
        }, params.toArray());

        log.info("[LC4J_HYBRID] PostgreSQL 关键词召回 版本={} 版本过滤={} keywords={} hits={}",
                safeVersion, safeVersion == null ? "ALL_VERSIONS" : "EXACT", terms, hits.size());
        for (KeywordHit hit : hits) {
            log.debug("[LC4J_HYBRID] 关键词命中 chunkId={} title={} version={} chunkIndex={} keywordScore={} matched={}",
                    hit.chunkId(),
                    hit.segment().metadata().getString("title"),
                    hit.segment().metadata().getString("version"),
                    hit.segment().metadata().getString("chunkIndex"),
                    formatScore(hit.keywordScore()), hit.matchedTerms());
        }
        return hits;
    }

    /** 合并向量路和关键词路，按 chunkId 去重并做分数融合 */
    private List<EmbeddingMatch<TextSegment>> mergeAndFuse(
            List<EmbeddingMatch<TextSegment>> vectorMatches,
            List<KeywordHit> keywordHits,
            int candidateK) {
        Map<String, CandidateBuilder> builders = new LinkedHashMap<>();

        for (EmbeddingMatch<TextSegment> match : vectorMatches) {
            if (match == null || match.embedded() == null) {
                continue;
            }
            String key = candidateKey(match.embedded());
            if (!StringUtils.hasText(key)) {
                continue;
            }
            CandidateBuilder builder = builders.computeIfAbsent(key, k -> new CandidateBuilder(k, match));
            builder.vectorScore = Math.max(builder.vectorScore, clamp01(match.score()));
        }

        for (KeywordHit hit : keywordHits) {
            if (hit == null || hit.segment() == null) {
                continue;
            }
            String key = StringUtils.hasText(hit.chunkId()) ? hit.chunkId() : candidateKey(hit.segment());
            if (!StringUtils.hasText(key)) {
                continue;
            }
            CandidateBuilder builder = builders.computeIfAbsent(key,
                    k -> new CandidateBuilder(k, new EmbeddingMatch<>(0.0, k, null, hit.segment())));
            builder.keywordScore = Math.max(builder.keywordScore, clamp01(hit.keywordScore()));
            // 关键词命中时优先用 kb_chunk 构造的带来源 metadata 的片段
            if (builder.segment == null || builder.segment.metadata().getString("chunkId") == null) {
                builder.segment = hit.segment();
            }
        }

        double vectorWeight = properties.getVectorWeight();
        double keywordWeight = properties.getKeywordWeight();
        List<EmbeddingMatch<TextSegment>> fused = new ArrayList<>();
        for (CandidateBuilder builder : builders.values()) {
            if (builder.segment == null) {
                continue;
            }
            double fusionScore = round4(vectorWeight * clamp01(builder.vectorScore)
                    + keywordWeight * clamp01(builder.keywordScore));
            // 用融合分构造候选：后续 rerank 是主排序，关闭/失败时按融合分排序兜底
            fused.add(new EmbeddingMatch<>(fusionScore, builder.key, null, builder.segment));
        }
        fused.sort(Comparator.comparingDouble((EmbeddingMatch<TextSegment> match) -> match.score()).reversed());
        return fused.stream().limit(Math.max(1, candidateK)).toList();
    }

    private List<String> extractTerms(String query) {
        if (!StringUtils.hasText(query)) {
            return List.of();
        }
        List<String> raw = new ArrayList<>();
        Matcher zh = ZH.matcher(query);
        while (zh.find()) {
            String seg = zh.group();
            for (int i = 0; i + 2 <= seg.length(); i++) {
                String term = seg.substring(i, i + 2);
                if (!STOP_TERMS.contains(term)) {
                    raw.add(term);
                }
            }
        }
        Matcher token = TOKEN.matcher(query);
        while (token.find()) {
            String term = token.group().toLowerCase();
            if (!STOP_TERMS.contains(term)) {
                raw.add(term);
            }
        }
        return raw.stream().distinct().limit(MAX_KEYWORD_TERMS).toList();
    }

    private String candidateKey(TextSegment segment) {
        if (segment == null) {
            return null;
        }
        String chunkId = segment.metadata().getString("chunkId");
        if (StringUtils.hasText(chunkId)) {
            return chunkId;
        }
        String text = segment.text();
        if (StringUtils.hasText(text)) {
            return "text:" + Integer.toHexString(text.hashCode());
        }
        return null;
    }

    private double clamp01(double value) {
        if (Double.isNaN(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }

    private double round4(double value) {
        return Math.round(value * 10000.0) / 10000.0;
    }

    private String formatScore(double value) {
        return String.format("%.4f", value);
    }

    private String abbreviate(String text, int maxLen) {
        if (text == null) return "";
        String oneLine = text.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= maxLen ? oneLine : oneLine.substring(0, maxLen) + "...";
    }

    private static final class CandidateBuilder {
        private final String key;
        private TextSegment segment;
        private double vectorScore;
        private double keywordScore;

        private CandidateBuilder(String key, EmbeddingMatch<TextSegment> vectorMatch) {
            this.key = key;
            this.segment = vectorMatch == null ? null : vectorMatch.embedded();
        }
    }

    private record KeywordHit(
            String chunkId,
            TextSegment segment,
            double keywordScore,
            int matchedTerms
    ) {
    }

    public record HybridSearchResult(
            List<EmbeddingMatch<TextSegment>> candidates,
            int vectorHits,
            int keywordHits
    ) {
    }
}
