package com.toolkit.excel.ai.service.guard;

import com.toolkit.excel.ai.config.AiGuardProperties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 护栏状态查询：返回当前 uid 的配置、缓存 key 数、令牌桶剩余令牌与日预算账本（已用/剩余）；
 * 功能 1/2/3/4 字段全部保留，Redis 异常时降级展示不阻断接口。
 */
@Service
public class AiGuardStatusService {

    private static final Logger log = LoggerFactory.getLogger(AiGuardStatusService.class);

    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final StringRedisTemplate redisTemplate;
    private final AiGuardProperties properties;
    private final AiAnswerCacheService cacheService;
    private final AiTokenBucketService tokenBucketService;
    private final AiBudgetLedgerService budgetLedgerService;

    public AiGuardStatusService(StringRedisTemplate redisTemplate,
                                AiGuardProperties properties,
                                AiAnswerCacheService cacheService,
                                AiTokenBucketService tokenBucketService,
                                AiBudgetLedgerService budgetLedgerService) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
        this.cacheService = cacheService;
        this.tokenBucketService = tokenBucketService;
        this.budgetLedgerService = budgetLedgerService;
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

        // 功能 4：日预算配置与当前 uid 今日账本（已用/剩余）
        result.put("budgetEnabled", properties.isBudgetEnabled());
        result.put("budgetScenes", properties.getBudgetScenes());
        result.put("budgetTtlSeconds", properties.getBudgetTtl() == null
                ? 0L : properties.getBudgetTtl().toSeconds());
        String budgetKey = budgetLedgerService.todayKey(uid);
        result.put("budgetKey", budgetKey);
        double todayBudgetUsed;
        double todayBudgetRemaining;
        try {
            todayBudgetUsed = budgetLedgerService.getTodayUsed(uid);
            todayBudgetRemaining = budgetLedgerService.getRemaining(uid);
        } catch (Exception e) {
            // 账本服务内部已降级，这里再兜底，保证状态接口不因 Redis 异常失败
            log.warn("[AI_GUARD] 读取日预算账本状态失败 uid={} key={} error={}",
                    uid, budgetKey, e.getMessage());
            todayBudgetUsed = 0D;
            todayBudgetRemaining = Math.max(0D, properties.getDailyBudgetTokens());
        }
        result.put("todayBudgetUsed", todayBudgetUsed);
        result.put("todayBudgetRemaining", todayBudgetRemaining);

        result.put("serverTime", LocalDateTime.now().format(TIME_FORMAT));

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
}
