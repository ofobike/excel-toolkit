package com.toolkit.excel.langchain4j.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * LangChain4j EmbeddingModel 的 Redis 缓存装饰器（与 Spring AI 侧 key 隔离）。
 *
 * <p>Key：{@code lc4j:emb:{modelName}:{dimension}:{sha256(segmentText)}}，TTL 30 天。</p>
 * <p>入库/查询时先查 Redis，命中直接复用向量，只对未命中的切片调用远程模型；</p>
 * <p>缓存读写失败时降级为直接调用模型，不影响入库主流程。</p>
 */
public class Lc4jCachingEmbeddingModel implements EmbeddingModel {

    private static final Logger log = LoggerFactory.getLogger(Lc4jCachingEmbeddingModel.class);
    private static final String KEY_PREFIX = "lc4j:emb:";
    private static final Duration CACHE_TTL = Duration.ofDays(30);

    private final EmbeddingModel delegate;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final String modelName;
    private final int dimension;

    public Lc4jCachingEmbeddingModel(EmbeddingModel delegate,
                                     StringRedisTemplate redisTemplate,
                                     ObjectMapper objectMapper,
                                     String modelName,
                                     int dimension) {
        this.delegate = delegate;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.modelName = StringUtils.hasText(modelName) ? modelName : "default";
        this.dimension = dimension;
    }

    @Override
    public Response<List<Embedding>> embedAll(List<TextSegment> segments) {
        if (segments == null || segments.isEmpty()) {
            return Response.from(List.of());
        }

        long start = System.currentTimeMillis();
        List<String> keys = new ArrayList<>(segments.size());
        for (TextSegment segment : segments) {
            keys.add(cacheKey(segment == null ? "" : segment.text()));
        }

        // 1. 批量查 Redis；缓存异常时按全部未命中处理，保证降级可用
        List<String> cachedValues = null;
        try {
            cachedValues = redisTemplate.opsForValue().multiGet(keys);
        } catch (Exception e) {
            log.warn("[LC4J_EMB_CACHE] multiGet failed, fallback to remote total={} error={}",
                    segments.size(), e.getMessage());
        }

        Embedding[] merged = new Embedding[segments.size()];
        List<Integer> missedIndices = new ArrayList<>();
        List<TextSegment> missedSegments = new ArrayList<>();
        List<String> missedKeys = new ArrayList<>();

        for (int i = 0; i < segments.size(); i++) {
            if (cachedValues != null && i < cachedValues.size()) {
                float[] vector = parseVector(keys.get(i), cachedValues.get(i));
                if (vector != null && vector.length == dimension) {
                    merged[i] = Embedding.from(vector);
                    continue;
                }
            }
            missedIndices.add(i);
            missedSegments.add(segments.get(i));
            missedKeys.add(keys.get(i));
        }

        int hitCount = segments.size() - missedSegments.size();
        int missCount = missedSegments.size();
        log.info("[LC4J_EMB_CACHE] total={} hit={} miss={} model={} dimension={}",
                segments.size(), hitCount, missCount, modelName, dimension);

        // 2. 仅对未命中切片调用远程模型（由 OpenAiEmbeddingModel 按 maxSegmentsPerBatch 分批）
        if (!missedSegments.isEmpty()) {
            Response<List<Embedding>> remoteResponse = delegate.embedAll(missedSegments);
            List<Embedding> remoteEmbeddings = remoteResponse == null ? null : remoteResponse.content();
            if (remoteEmbeddings == null || remoteEmbeddings.size() != missedSegments.size()) {
                throw new IllegalStateException("embedding 返回数量与请求数量不一致: expected="
                        + missedSegments.size() + " actual="
                        + (remoteEmbeddings == null ? 0 : remoteEmbeddings.size()));
            }

            for (int j = 0; j < missedIndices.size(); j++) {
                int originalIndex = missedIndices.get(j);
                Embedding embedding = remoteEmbeddings.get(j);
                merged[originalIndex] = embedding;
                writeCache(missedKeys.get(j), embedding.vector());
            }
        }

        log.info("[LC4J_EMB_CACHE] done total={} hit={} miss={} cost={}ms",
                segments.size(), hitCount, missCount, System.currentTimeMillis() - start);
        return Response.from(Arrays.asList(merged));
    }

    private String cacheKey(String text) {
        return KEY_PREFIX + modelName + ":" + dimension + ":" + sha256(text);
    }

    private float[] parseVector(String key, String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            float[] vector = objectMapper.readValue(json, float[].class);
            if (vector != null && vector.length != dimension) {
                log.warn("[LC4J_EMB_CACHE] dimension mismatch key={} expected={} actual={}",
                        key, dimension, vector.length);
                return null;
            }
            return vector;
        } catch (Exception e) {
            log.warn("[LC4J_EMB_CACHE] parse cache failed key={} error={}", key, e.getMessage());
            return null;
        }
    }

    private void writeCache(String key, float[] vector) {
        if (vector == null || vector.length == 0) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(vector), CACHE_TTL);
        } catch (Exception e) {
            log.warn("[LC4J_EMB_CACHE] write cache failed key={} error={}", key, e.getMessage());
        }
    }

    private String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((input == null ? "" : input).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
