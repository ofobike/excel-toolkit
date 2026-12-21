package com.toolkit.excel.ai.service.guard;

import com.toolkit.excel.ai.config.AiGuardProperties;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * 回答缓存服务：把成功响应 JSON 写入 Redis，TTL 到期自动清理（自愈）。
 */
@Service
public class AiAnswerCacheService {

    private static final Logger log = LoggerFactory.getLogger(AiAnswerCacheService.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final AiGuardProperties properties;

    public AiAnswerCacheService(StringRedisTemplate redisTemplate,
                                ObjectMapper objectMapper,
                                AiGuardProperties properties) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    /**
     * 缓存 key：prefix + scene:uid:sha256(scene|question|sortedParams)
     */
    public String buildKey(String scene, String uid, String question, Map<String, Object> params) {
        Map<String, Object> sorted = new TreeMap<>();
        if (params != null) {
            sorted.putAll(params);
        }
        String canonical = scene + "|" + question + "|" + sorted;
        return properties.getCacheKeyPrefix() + scene + ":" + uid + ":"
                + sha256(canonical).substring(0, 32);
    }

    /** 读取缓存；异常时返回 null，不影响主流程 */
    public String get(String key) {
        try {
            return redisTemplate.opsForValue().get(key);
        } catch (Exception e) {
            log.warn("[AI_GUARD] 读取缓存失败 key={} error={}", key, e.getMessage());
            return null;
        }
    }

    /** 写入缓存并设置 TTL */
    public void put(String key, Object response) {
        if (!properties.isCacheEnabled()) {
            return;
        }
        try {
            String json = objectMapper.writeValueAsString(response);
            redisTemplate.opsForValue().set(key, json, properties.getCacheTtl());
            log.info("[AI_GUARD] 缓存写入 key={} ttl={}s chars={}",
                    key, properties.getCacheTtl().toSeconds(), json.length());
        } catch (Exception e) {
            log.warn("[AI_GUARD] 写入缓存失败 key={} error={}", key, e.getMessage());
        }
    }

    public void evict(String key) {
        try {
            redisTemplate.delete(key);
        } catch (Exception e) {
            log.warn("[AI_GUARD] 删除缓存失败 key={} error={}", key, e.getMessage());
        }
    }

    public Long getTtlSeconds(String key) {
        try {
            return redisTemplate.getExpire(key);
        } catch (Exception e) {
            return null;
        }
    }

    private String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(bytes);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}