package com.toolkit.excel.ai.service.rag;

import com.toolkit.excel.ai.config.RagProperties;
import com.toolkit.excel.ai.security.SensitiveDataMasker;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 第二道闸：Rerank 精排
 * - 配置了 app.rag.rerank-url → 调用远程 rerank 接口（如 bge-reranker / Cohere / Jina 兼容接口）
 * - 没配置或调用失败 → 本地兜底（0.7 * 向量分 + 0.3 * 关键词覆盖率）
 */
@Service
public class RerankService {

    private static final Logger log = LoggerFactory.getLogger(RerankService.class);

    private static final Pattern ZH = Pattern.compile("[\\u4e00-\\u9fa5]{2,}");
    private static final Pattern EN = Pattern.compile("[A-Za-z]{3,}");

    private final RagProperties properties;
    private final RestClient restClient = RestClient.create();

    public RerankService(RagProperties properties) {
        this.properties = properties;
    }

    /** 精排结果：文档 + 精排分 */
    public record RankedDoc(Document document, double score) {
    }

    public List<RankedDoc> rerank(String query, List<Document> candidates, int topN) {
        if (candidates == null || candidates.isEmpty()) {
            log.info("[RAG_RERANK] candidates=0 跳过精排");
            return List.of();
        }

        boolean useRemote = properties.isRerankEnabled()
                && StringUtils.hasText(properties.getRerankUrl());
        String mode = useRemote ? "remote" : "local";

        log.info("[RAG_RERANK] 开始 query={} mode={} candidates={} topN={}",
                SensitiveDataMasker.maskAndTruncate(query, 80),
                mode, candidates.size(), topN);
        logCandidateDocs(candidates);

        if (useRemote) {
            try {
                List<RankedDoc> remote = remoteRerank(query, candidates, topN);
                log.info("[RAG_RERANK] mode=remote candidates={} final={}",
                        candidates.size(), remote.size());
                logRankedDocs("精排结果", remote);
                return remote;
            } catch (Exception e) {
                log.warn("[RAG_RERANK] 远程 rerank 失败，回退本地 rerank: {}",
                        e.getMessage());
            }
        }

        List<RankedDoc> local = localRerank(query, candidates, topN);
        log.info("[RAG_RERANK] mode=local candidates={} final={}",
                candidates.size(), local.size());
        logRankedDocs("精排结果", local);
        return local;
    }

    /**
     * 远程 rerank 请求：
     * POST {rerankUrl}
     * { "model": "...", "query": "...", "documents": ["...", "..."], "top_n": 4 }
     * 返回兼容 {"results":[{"index":0,"relevance_score":0.92}, ...]}
     */
    private List<RankedDoc> remoteRerank(String query, List<Document> candidates, int topN) {
        String url = resolveRerankUrl();
        long start = System.currentTimeMillis();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.getRerankModel());
        body.put("query", query);
        body.put("documents", candidates.stream()
                .map(doc -> doc.getText() == null ? "" : doc.getText())
                .toList());
        body.put("top_n", topN);

        log.info("[RAG_RERANK] 远程请求 url={} model={} documents={} topN={}",
                url, properties.getRerankModel(), candidates.size(), topN);

        Map<String, Object> resp = restClient.post()
                .uri(url)
                .contentType(MediaType.APPLICATION_JSON)
                .headers(headers -> {
                    if (StringUtils.hasText(properties.getRerankApiKey())) {
                        headers.setBearerAuth(properties.getRerankApiKey());
                    }
                })
                .body(body)
                .retrieve()
                .body(new ParameterizedTypeReference<Map<String, Object>>() {
                });

        long cost = System.currentTimeMillis() - start;
        if (resp == null) {
            throw new IllegalStateException("rerank 返回为空");
        }

        Object raw = resp.get("results") != null ? resp.get("results") : resp.get("data");
        int resultCount = raw instanceof List<?> list ? list.size() : 0;
        log.info("[RAG_RERANK] 远程返回 cost={}ms resultsCount={}", cost, resultCount);

        if (!(raw instanceof List<?> list)) {
            throw new IllegalStateException("rerank 返回格式不支持: "
                    + SensitiveDataMasker.maskAndTruncate(String.valueOf(resp), 300));
        }

        List<RankedDoc> ranked = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            Number indexNum = toNumber(map.get("index"));
            if (indexNum == null) {
                continue;
            }
            int index = indexNum.intValue();
            if (index < 0 || index >= candidates.size()) {
                continue;
            }
            Object scoreValue = map.get("relevance_score") != null
                    ? map.get("relevance_score") : map.get("score");
            Number scoreNum = toNumber(scoreValue);
            double score = scoreNum == null ? 0.0 : scoreNum.doubleValue();
            ranked.add(new RankedDoc(candidates.get(index), score));
        }

        ranked.sort(Comparator.comparingDouble(RankedDoc::score).reversed());
        return ranked.stream().limit(Math.max(1, topN)).toList();
    }

    /** 本地兜底精排：0.7 * 向量分 + 0.3 * 关键词覆盖率 */
    private List<RankedDoc> localRerank(String query, List<Document> candidates, int topN) {
        List<String> terms = extractTerms(query);
        List<RankedDoc> ranked = new ArrayList<>();

        for (Document doc : candidates) {
            double vector = doc.getScore() == null ? 0.0
                    : Math.max(0.0, Math.min(1.0, doc.getScore()));
            String text = doc.getText() == null ? "" : doc.getText().toLowerCase();

            double coverage = 0.0;
            if (!terms.isEmpty()) {
                int hit = 0;
                for (String term : terms) {
                    if (text.contains(term)) {
                        hit++;
                    }
                }
                coverage = (double) hit / terms.size();
            }

            double score = 0.7 * vector + 0.3 * coverage;
            score = Math.round(score * 10000.0) / 10000.0;
            ranked.add(new RankedDoc(doc, score));
        }

        ranked.sort(Comparator.comparingDouble(RankedDoc::score).reversed());
        return ranked.stream().limit(Math.max(1, topN)).toList();
    }

    /** 打印粗筛候选：标题、章节、向量分、chunkId */
    private void logCandidateDocs(List<Document> candidates) {
        for (int i = 0; i < candidates.size(); i++) {
            Document doc = candidates.get(i);
            log.info("[RAG_RERANK] 候选[{}] title={} section={} vectorScore={} chunkId={}",
                    i + 1,
                    doc.getMetadata().getOrDefault("title", "?"),
                    doc.getMetadata().getOrDefault("section", "?"),
                    doc.getScore(),
                    doc.getId());
        }
    }

    /** 打印精排结果：排名、标题、章节、精排分、原向量分 */
    private void logRankedDocs(String stage, List<RankedDoc> ranked) {
        for (int i = 0; i < ranked.size(); i++) {
            RankedDoc r = ranked.get(i);
            Document doc = r.document();
            log.info("[RAG_RERANK] {}[{}] title={} section={} rerankScore={} vectorScore={} chunkId={}",
                    stage, i + 1,
                    doc.getMetadata().getOrDefault("title", "?"),
                    doc.getMetadata().getOrDefault("section", "?"),
                    r.score(),
                    doc.getScore(),
                    doc.getId());
        }
    }

    /** 兼容配置 https://api.edgefn.net/v1 或 https://api.edgefn.net/v1/rerank */
    private String resolveRerankUrl() {
        String url = properties.getRerankUrl() == null ? "" : properties.getRerankUrl().trim();
        if (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        if (url.endsWith("/v1")) {
            url = url + "/rerank";
        }
        return url;
    }

    private List<String> extractTerms(String query) {
        List<String> terms = new ArrayList<>();
        if (!StringUtils.hasText(query)) {
            return terms;
        }
        String lower = query.toLowerCase();

        Matcher zh = ZH.matcher(lower);
        while (zh.find()) {
            String seg = zh.group();
            for (int i = 0; i + 2 <= seg.length(); i++) {
                terms.add(seg.substring(i, i + 2));
            }
        }

        Matcher en = EN.matcher(lower);
        while (en.find()) {
            terms.add(en.group());
        }

        return terms.stream().distinct().toList();
    }

    private Number toNumber(Object value) {
        if (value instanceof Number n) {
            return n;
        }
        if (value instanceof String s) {
            try {
                return Double.parseDouble(s);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}