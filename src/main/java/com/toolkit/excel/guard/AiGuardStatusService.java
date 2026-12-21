package com.toolkit.excel.guard;

import com.toolkit.excel.config.AiGuardProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 护栏状态查询：返回当前 uid 的配置、缓存 key 数、今日账本与令牌桶剩余令牌；
 * 功能 1/2/3 字段全部保留，Redis 异常时降级展示不阻断接口。
 */
@Service
public class AiGuardStatusService {

    private static final Logger log = LoggerFactory.getLogger(AiGuardStatusService.class);

    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DAY_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd");

    private final StringRedisTemplate redisTemplate;
    private final AiGuardProperties properties;
    private final AiAnswerCacheService cacheService;
    private final AiTokenBucketService tokenBucketService;

    public AiGuardStatusService(StringRedisTemplate redisTemplate,
                                AiGuardProperties properties,
                                AiAnswerCacheService cacheService,
                                AiTokenBucketService tokenBucketService) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
        this.cacheService = cacheService;
        this.tokenBucketService = tokenBucketService;
    }

    public Map<String, Object> status(String uid) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("uid", uid);
        result.put("enabled", properties.isEnabled());
        result.put("cacheEnabled", properties.isCacheEnabled());
        result.put("cacheTtlSeconds", properties.getCacheTtl().toSeconds());
        result.put("cacheKeyPrefix", properties.getCacheKeyPrefix());
        result.put("cacheScenes", properties.getCacheScenes());
        result.put("userIdHeader", properties.getUserIdHeader());
        result.put("dailyBudgetTokens", properties.getDailyBudgetTokens());
        result.put("rateCapacity", properties.getRateCapacity());
        result.put("rateRefillSeconds", properties.getRateRefillSeconds());

        // 功能 3：令牌桶配置与当前 uid 各场景剩余令牌（只读计算，不扣减）
        result.put("rateLimitEnabled", properties.isRateLimitEnabled());
        result.put("rateLimitScenes", properties.getRateLimitScenes());
        result.put("rateKeyPrefix", properties.getRateKeyPrefix());
        Map<String, Object> rateBuckets = new LinkedHashMap<>();
        List<String> rateScenes = properties.getRateLimitScenes();
        if (rateScenes != null) {
            for (String scene : rateScenes) {
                try {
                    rateBuckets.put(scene, tokenBucketService.peek(scene, uid));
                } catch (Exception e) {
                    // peek 内部已降级，这里再兜底一层，保证状态接口始终可用
                    log.warn("[AI_GUARD] 读取令牌桶剩余令牌失败 scene={} uid={} error={}",
                            scene, uid, e.getMessage());
                    rateBuckets.put(scene, properties.getRateCapacity());
                }
            }
        }
        result.put("rateBuckets", rateBuckets);

        result.put("serverTime", LocalDateTime.now().format(TIME_FORMAT));

        String today = LocalDate.now().format(DAY_FORMAT);
        String budgetKey = properties.getBudgetKeyPrefix() + uid + ":" + today;
        result.put("budgetKey", budgetKey);
        result.put("todayBudgetUsed", readDouble(budgetKey));

        boolean redisOk = true;
        int cacheKeyCount = 0;
        List<String> sampleKeys = List.of();
        try {
            // 演示用小数据量可以 keys；生产可用 SCAN
            Set<String> keys = redisTemplate.keys(
                    properties.getCacheKeyPrefix() + "*:" + uid + ":*");
            if (keys != null) {
                cacheKeyCount = keys.size();
                sampleKeys = keys.stream().limit(5).toList();
            }
        } catch (Exception e) {
            redisOk = false;
            log.warn("[AI_GUARD] 状态查询读取缓存 key 失败 uid={} error={}", uid, e.getMessage());
        }
        result.put("redisOk", redisOk);
        result.put("cacheKeyCount", cacheKeyCount);
        result.put("sampleCacheKeys", sampleKeys);
        return result;
    }

    private double readDouble(String key) {
        try {
            String value = redisTemplate.opsForValue().get(key);
            return value == null ? 0D : Double.parseDouble(value);
        } catch (Exception e) {
            log.warn("[AI_GUARD] 读取预算账本失败 key={} error={}", key, e.getMessage());
            return 0D;
        }
    }
}
