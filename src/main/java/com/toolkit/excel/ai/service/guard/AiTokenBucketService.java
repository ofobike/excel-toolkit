package com.toolkit.excel.ai.service.guard;

import com.toolkit.excel.ai.config.AiGuardProperties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 功能 3：基于 Redis + Lua 的原子令牌桶限流。
 *
 * <p>存储结构：key = rateKeyPrefix + scene + ":" + uid，Hash 字段 tokens（当前令牌数）、
 * lastRefill（上次补充时间，毫秒）。首次访问初始化 tokens=capacity；
 * 每次访问按 (now - lastRefill) / (rateRefillSeconds * 1000) 补充令牌并封顶 capacity，
 * 请求消耗 1 个令牌，不足则拒绝；回写 tokens / lastRefill 并刷新 EXPIRE，
 * TTL = max(60, capacity * rateRefillSeconds * 2) 秒用于自愈（长期不访问自动清理）。</p>
 *
 * <p>降级策略：Redis 异常或脚本返回异常时记录 warn 日志并 fail-open（返回允许），
 * 避免限流组件故障阻断正常问答；peek 在异常时返回桶容量。</p>
 */
@Service
public class AiTokenBucketService {

    private static final Logger log = LoggerFactory.getLogger(AiTokenBucketService.class);

    /** 令牌桶最小 TTL（秒） */
    private static final long MIN_TTL_SECONDS = 60L;

    /**
     * 原子令牌桶 Lua 脚本。
     * KEYS[1] = 桶 key；ARGV[1] = 当前毫秒时间戳；ARGV[2] = 容量；
     * ARGV[3] = 补充间隔毫秒（<=0 表示不补充）；ARGV[4] = TTL 秒。
     * 返回 {allowed(0/1), tokens, capacity, lastRefill}。
     */
    private static final String LUA_SCRIPT = """
            local key = KEYS[1]
            local now = tonumber(ARGV[1])
            local capacity = tonumber(ARGV[2])
            local refillMs = tonumber(ARGV[3])
            local ttlSeconds = tonumber(ARGV[4])

            local values = redis.call('HMGET', key, 'tokens', 'lastRefill')
            local tokens = tonumber(values[1])
            local lastRefill = tonumber(values[2])

            if tokens == nil or lastRefill == nil then
                -- 首次访问：桶初始化为满容量
                tokens = capacity
                lastRefill = now
            else
                if tokens > capacity then
                    tokens = capacity
                end
                if refillMs > 0 and now > lastRefill then
                    local added = math.floor((now - lastRefill) / refillMs)
                    if added > 0 then
                        tokens = math.min(capacity, tokens + added)
                        -- 只推进已补充令牌对应的整数个周期，保留不足一个周期的余量
                        lastRefill = lastRefill + added * refillMs
                    end
                end
            end

            local allowed = 0
            if tokens >= 1 then
                tokens = tokens - 1
                allowed = 1
            end

            redis.call('HSET', key, 'tokens', tokens, 'lastRefill', lastRefill)
            if ttlSeconds > 0 then
                redis.call('EXPIRE', key, ttlSeconds)
            end

            return {allowed, tokens, capacity, lastRefill}
            """;

    @SuppressWarnings("rawtypes")
    private static final DefaultRedisScript<List> TOKEN_BUCKET_SCRIPT =
            new DefaultRedisScript<>(LUA_SCRIPT, List.class);

    private final StringRedisTemplate redisTemplate;
    private final AiGuardProperties properties;

    public AiTokenBucketService(StringRedisTemplate redisTemplate,
                                AiGuardProperties properties) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
    }

    /**
     * 令牌桶结果。
     *
     * @param allowed           本次请求是否放行
     * @param remainingTokens   本次消耗后的剩余令牌数（拒绝时为当前剩余）
     * @param capacity          桶容量
     * @param retryAfterSeconds 预计等待多久后补充出下一个令牌（秒）；允许或不补充时为 0
     */
    public record TokenBucketResult(boolean allowed,
                                    int remainingTokens,
                                    int capacity,
                                    long retryAfterSeconds) {
    }

    /** 桶 key：rateKeyPrefix + scene + ":" + uid */
    public String buildKey(String scene, String uid) {
        return properties.getRateKeyPrefix() + scene + ":" + uid;
    }

    /**
     * 尝试获取 1 个令牌（原子 Lua 扣减）。
     * Redis 异常时降级放行，并记录 warn。
     */
    public TokenBucketResult tryAcquire(String scene, String uid) {
        String key = buildKey(scene, uid);
        int capacity = Math.max(1, properties.getRateCapacity());
        int refillSeconds = properties.getRateRefillSeconds();
        long refillMs = refillSeconds > 0 ? refillSeconds * 1000L : 0L;
        long ttlSeconds = Math.max(MIN_TTL_SECONDS,
                (long) capacity * Math.max(refillSeconds, 0) * 2L);
        long now = System.currentTimeMillis();

        try {
            List<?> raw = redisTemplate.execute(
                    TOKEN_BUCKET_SCRIPT,
                    Collections.singletonList(key),
                    String.valueOf(now),
                    String.valueOf(capacity),
                    String.valueOf(refillMs),
                    String.valueOf(ttlSeconds));
            if (raw == null || raw.size() < 4) {
                log.warn("[AI_GUARD] 令牌桶脚本返回异常，降级放行 scene={} uid={} key={}",
                        scene, uid, key);
                return degraded(capacity);
            }

            boolean allowed = toLong(raw.get(0)) == 1L;
            int remaining = (int) Math.max(0L, toLong(raw.get(1)));
            int actualCapacity = (int) Math.max(0L, toLong(raw.get(2)));
            long lastRefill = toLong(raw.get(3));

            long retryAfterSeconds = 0L;
            if (!allowed && refillMs > 0) {
                long waitMs = lastRefill + refillMs - now;
                retryAfterSeconds = Math.max(1L, (waitMs + 999L) / 1000L);
            }

            if (allowed) {
                log.info("[AI_GUARD] rate=allow scene={} uid={} remaining={} capacity={}",
                        scene, uid, remaining, actualCapacity);
            } else {
                log.info("[AI_GUARD] rate=limited scene={} uid={} remaining={} capacity={} retryAfter={}s",
                        scene, uid, remaining, actualCapacity, retryAfterSeconds);
            }
            return new TokenBucketResult(allowed, remaining, actualCapacity, retryAfterSeconds);
        } catch (Exception e) {
            log.warn("[AI_GUARD] 令牌桶 Redis 异常，降级放行 scene={} uid={} key={} error={}",
                    scene, uid, key, e.getMessage());
            return degraded(capacity);
        }
    }

    /**
     * 只读计算当前可用令牌数（不扣减、不写回），供状态接口展示。
     * 桶不存在时返回容量；Redis 异常时记录 warn 并返回容量。
     */
    public int peek(String scene, String uid) {
        String key = buildKey(scene, uid);
        int capacity = Math.max(1, properties.getRateCapacity());
        int refillSeconds = properties.getRateRefillSeconds();
        long refillMs = refillSeconds > 0 ? refillSeconds * 1000L : 0L;

        try {
            List<Object> values = redisTemplate.opsForHash()
                    .multiGet(key, Arrays.<Object>asList("tokens", "lastRefill"));
            if (values == null || values.size() < 2
                    || values.get(0) == null || values.get(1) == null) {
                return capacity;
            }
            long tokens = Long.parseLong(values.get(0).toString());
            long lastRefill = Long.parseLong(values.get(1).toString());
            long now = System.currentTimeMillis();
            if (refillMs > 0 && now > lastRefill) {
                tokens += (now - lastRefill) / refillMs;
            }
            if (tokens > capacity) {
                tokens = capacity;
            }
            if (tokens < 0) {
                tokens = 0;
            }
            return (int) tokens;
        } catch (Exception e) {
            log.warn("[AI_GUARD] 令牌桶只读查询 Redis 异常，降级返回容量 scene={} uid={} key={} error={}",
                    scene, uid, key, e.getMessage());
            return capacity;
        }
    }

    private TokenBucketResult degraded(int capacity) {
        return new TokenBucketResult(true, capacity, capacity, 0L);
    }

    private long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null) {
            return 0L;
        }
        try {
            return Long.parseLong(value.toString());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }
}
