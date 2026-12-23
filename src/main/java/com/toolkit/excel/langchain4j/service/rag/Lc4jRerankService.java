package com.toolkit.excel.langchain4j.service.rag;

import com.toolkit.excel.langchain4j.config.Lc4jRagProperties;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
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
 * LangChain4j RAG 第二道闸：rerank 精排。
 * <p>
 * 职责：
 * 1. 对第一道闸（向量粗筛）返回的候选片段做语义精排；
 * 2. 优先调用远程 rerank 接口（bge-reranker 等），失败时回退本地精排；
 * 3. 只负责排序和截断，不重新检索、不修改版本过滤结果。
 */
@Service
public class Lc4jRerankService {

    private static final Logger log = LoggerFactory.getLogger(Lc4jRerankService.class);

    /** 用于本地兜底精排的关键词提取：中文连续片段 + 英文单词 */
    private static final Pattern ZH = Pattern.compile("[\\u4e00-\\u9fa5]{2,}");
    private static final Pattern EN = Pattern.compile("[A-Za-z]{3,}");

    private final Lc4jRagProperties properties;
    private final RestClient restClient;

    public Lc4jRerankService(Lc4jRagProperties properties) {
        this.properties = properties;
        // rerank 是一次额外远程调用，必须设置超时，避免拖慢整个 RAG 查询
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(5000);
        requestFactory.setReadTimeout(15000);
        this.restClient = RestClient.builder().requestFactory(requestFactory).build();
    }

    /**
     * 精排结果：保留原始向量粗筛分和最终精排分，便于日志、排障和后续 Trace 展示。
     */
    public record RankedSegment(
            EmbeddingMatch<TextSegment> match,
            double vectorScore,
            double rerankScore,
            String mode
    ) {
    }

    /**
     * 对粗筛候选做精排，返回最终 topN。
     * 关闭 rerank 时直接按向量分截断；远程失败时回退本地精排。
     */
    public List<RankedSegment> rerank(String query, List<EmbeddingMatch<TextSegment>> candidates, int topN) {
        if (candidates == null || candidates.isEmpty()) {
            log.info("[LC4J_RERANK] 没有粗筛候选，跳过精排 query={}", abbreviate(query, 80));
            return List.of();
        }

        int safeTopN = Math.max(1, topN);
        if (!properties.isRerankEnabled()) {
            log.info("[LC4J_RERANK] 精排开关未开启，直接按向量分截断 candidates={} topN={}",
                    candidates.size(), safeTopN);
            return vectorTopN(candidates, safeTopN);
        }

        boolean useRemote = StringUtils.hasText(properties.getRerankUrl());
        String mode = useRemote ? "remote" : "local";
        log.info("[LC4J_RERANK] 开始精排 query={} mode={} candidates={} topN={}",
                abbreviate(query, 80), mode, candidates.size(), safeTopN);
        logCandidates(candidates);

        if (useRemote) {
            long start = System.currentTimeMillis();
            try {
                List<RankedSegment> remote = remoteRerank(query, candidates, safeTopN);
                log.info("[LC4J_RERANK] 精排完成 mode=remote candidates={} final={} cost={}ms",
                        candidates.size(), remote.size(), System.currentTimeMillis() - start);
                logRanked("远程精排结果", remote);
                return remote;
            } catch (Exception e) {
                log.warn("[LC4J_RERANK] 远程精排失败，回退本地精排 error={}", e.getMessage());
            }
        }

        long start = System.currentTimeMillis();
        List<RankedSegment> local = localRerank(query, candidates, safeTopN);
        log.info("[LC4J_RERANK] 精排完成 mode=local candidates={} final={} cost={}ms",
                candidates.size(), local.size(), System.currentTimeMillis() - start);
        logRanked("本地精排结果", local);
        return local;
    }

    /**
     * 远程 rerank：
     * POST {rerankUrl}
     * body: {"model":"...","query":"...","documents":["..."],"top_n":4}
     * 兼容返回 {"results":[{"index":0,"relevance_score":0.92}]} 或 {"data":[...]}
     */
    private List<RankedSegment> remoteRerank(String query,
                                             List<EmbeddingMatch<TextSegment>> candidates,
                                             int topN) {
        String url = resolveRerankUrl();
        if (!StringUtils.hasText(url)) {
            throw new IllegalStateException("rerank-url 未配置");
        }

        List<String> documents = candidates.stream()
                .map(match -> match.embedded() == null ? "" : nullToEmpty(match.embedded().text()))
                .toList();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.getRerankModel());
        body.put("query", query);
        body.put("documents", documents);
        body.put("top_n", topN);

        log.info("[LC4J_RERANK] 远程请求 url={} model={} documents={} topN={}",
                url, properties.getRerankModel(), documents.size(), topN);
        long start = System.currentTimeMillis();
        Map<String, Object> response = restClient.post()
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

        if (response == null) {
            throw new IllegalStateException("远程 rerank 返回为空");
        }
        Object raw = response.get("results") != null ? response.get("results") : response.get("data");
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalStateException("远程 rerank 返回格式不支持或结果为空");
        }
        log.info("[LC4J_RERANK] 远程返回 cost={}ms resultsCount={}",
                System.currentTimeMillis() - start, list.size());

        List<RankedSegment> ranked = new ArrayList<>();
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
            Number scoreNum = toNumber(map.get("relevance_score") != null
                    ? map.get("relevance_score") : map.get("score"));
            if (scoreNum == null) {
                continue;
            }
            EmbeddingMatch<TextSegment> candidate = candidates.get(index);
            ranked.add(new RankedSegment(candidate, candidate.score(), scoreNum.doubleValue(), "remote"));
        }

        if (ranked.isEmpty()) {
            throw new IllegalStateException("远程 rerank 无有效结果");
        }
        ranked.sort(Comparator.comparingDouble(RankedSegment::rerankScore).reversed());
        return ranked.stream().limit(topN).toList();
    }

    /**
     * 本地兜底精排：0.7 * 向量分 + 0.3 * 关键词覆盖率。
     * 注意这是降级方案，只用于远程 rerank 不可用时保证链路可用，不能替代远程语义精排。
     */
    private List<RankedSegment> localRerank(String query,
                                            List<EmbeddingMatch<TextSegment>> candidates,
                                            int topN) {
        List<String> terms = extractTerms(query);
        List<RankedSegment> ranked = new ArrayList<>();
        for (EmbeddingMatch<TextSegment> candidate : candidates) {
            double vectorScore = clamp01(candidate.score());
            String text = candidate.embedded() == null ? "" : nullToEmpty(candidate.embedded().text());
            String lower = text.toLowerCase();

            double coverage = 0.0;
            if (!terms.isEmpty()) {
                int hit = 0;
                for (String term : terms) {
                    if (lower.contains(term)) {
                        hit++;
                    }
                }
                coverage = (double) hit / terms.size();
            }
            double score = round4(0.7 * vectorScore + 0.3 * coverage);
            ranked.add(new RankedSegment(candidate, candidate.score(), score, "local"));
        }
        ranked.sort(Comparator.comparingDouble(RankedSegment::rerankScore).reversed());
        return ranked.stream().limit(topN).toList();
    }

    /** 关闭 rerank 或兜底时使用：按向量粗筛分截断，不改排序 */
    private List<RankedSegment> vectorTopN(List<EmbeddingMatch<TextSegment>> candidates, int topN) {
        return candidates.stream()
                .limit(topN)
                .map(match -> new RankedSegment(match, match.score(), match.score(), "vector"))
                .toList();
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

    private void logCandidates(List<EmbeddingMatch<TextSegment>> candidates) {
        for (int i = 0; i < candidates.size(); i++) {
            EmbeddingMatch<TextSegment> match = candidates.get(i);
            TextSegment segment = match.embedded();
            log.info("[LC4J_RERANK] 粗筛候选[{}] title={} version={} chunkIndex={} 向量分={}",
                    i + 1,
                    segment == null ? "?" : segment.metadata().getString("title"),
                    segment == null ? "?" : segment.metadata().getString("version"),
                    segment == null ? "?" : segment.metadata().getString("chunkIndex"),
                    formatScore(match.score()));
        }
    }

    private void logRanked(String stage, List<RankedSegment> ranked) {
        for (int i = 0; i < ranked.size(); i++) {
            RankedSegment r = ranked.get(i);
            TextSegment segment = r.match().embedded();
            log.info("[LC4J_RERANK] {}[{}] title={} version={} chunkIndex={} 精排分={} 向量分={} 模式={}",
                    stage, i + 1,
                    segment == null ? "?" : segment.metadata().getString("title"),
                    segment == null ? "?" : segment.metadata().getString("version"),
                    segment == null ? "?" : segment.metadata().getString("chunkIndex"),
                    formatScore(r.rerankScore()), formatScore(r.vectorScore()), r.mode());
        }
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

    private String nullToEmpty(String text) {
        return text == null ? "" : text;
    }

    private String abbreviate(String text, int maxLen) {
        if (text == null) {
            return "";
        }
        String oneLine = text.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= maxLen ? oneLine : oneLine.substring(0, maxLen) + "...";
    }
}
