package com.toolkit.excel.ai.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/**
 * 带 Redis 缓存的 EmbeddingModel 装饰器：
 * - Key = rag:emb:{modelName}:{sha256(text)}
 * - Value = float[] 向量的 JSON 字符串（TTL 30 天）
 * 相同切片文本直接复用 Redis 中的向量，省模型调用费且大幅提升入库速度。
 */
public class CachingEmbeddingModel implements EmbeddingModel {

    private static final Logger log = LoggerFactory.getLogger(CachingEmbeddingModel.class);
    private static final String KEY_PREFIX = "rag:emb:";
    private static final Duration CACHE_TTL = Duration.ofDays(30);

    private final EmbeddingModel delegate;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final String modelName;

    public CachingEmbeddingModel(EmbeddingModel delegate,
                                 StringRedisTemplate redisTemplate,
                                 ObjectMapper objectMapper,
                                 String modelName) {
        this.delegate = delegate;
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.modelName = StringUtils.hasText(modelName) ? modelName : "default";
    }

    @Override
    public EmbeddingResponse call(EmbeddingRequest request) {
        List<String> texts = request.getInstructions();
        if (texts == null || texts.isEmpty()) {
            return delegate.call(request);
        }

        // 1. 先查 Redis 缓存，记录命中和未命中的下标
        float[][] finalVectors = new float[texts.size()][];
        List<Integer> missedIndices = new ArrayList<>();
        List<String> missedTexts = new ArrayList<>();

        for (int i = 0; i < texts.size(); i++) {
            String text = texts.get(i) == null ? "" : texts.get(i);
            float[] cached = readCache(cacheKey(text));
            if (cached != null) {
                finalVectors[i] = cached;
            } else {
                missedIndices.add(i);
                missedTexts.add(text);
            }
        }

        int hitCount = texts.size() - missedTexts.size();

        // 2. 仅对未命中的文本调用远程 Embedding 模型，并回写 Redis
        if (!missedTexts.isEmpty()) {
            EmbeddingResponse remoteResp = delegate.call(new EmbeddingRequest(missedTexts, request.getOptions()));
            List<Embedding> remoteEmbeddings = remoteResp.getResults();
            for (int j = 0; j < missedIndices.size() && j < remoteEmbeddings.size(); j++) {
                int origIdx = missedIndices.get(j);
                float[] vec = remoteEmbeddings.get(j).getOutput();
                finalVectors[origIdx] = vec;
                writeCache(cacheKey(missedTexts.get(j)), vec);
            }
        }

        log.info("[EMB_CACHE] model={} total={} hit={} miss={}",
                modelName, texts.size(), hitCount, missedTexts.size());

        // 3. 按原顺序组装 EmbeddingResponse 返回
        List<Embedding> merged = new ArrayList<>(texts.size());
        for (int i = 0; i < texts.size(); i++) {
            merged.add(new Embedding(finalVectors[i], i));
        }
        return new EmbeddingResponse(merged);
    }

    @Override
    public float[] embed(Document document) {
        String text = document.getText() == null ? "" : document.getText();
        EmbeddingResponse resp = call(new EmbeddingRequest(List.of(text), null));
        return resp.getResult().getOutput();
    }

    private String cacheKey(String text) {
        return KEY_PREFIX + modelName + ":" + sha256(text);
    }

    private float[] readCache(String key) {
        try {
            String json = redisTemplate.opsForValue().get(key);
            if (!StringUtils.hasText(json)) {
                return null;
            }
            return objectMapper.readValue(json, float[].class);
        } catch (Exception e) {
            log.warn("[EMB_CACHE] 读取缓存失败 key={} error={}", key, e.getMessage());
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
            log.warn("[EMB_CACHE] 写入缓存失败 key={} error={}", key, e.getMessage());
        }
    }

    private String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
