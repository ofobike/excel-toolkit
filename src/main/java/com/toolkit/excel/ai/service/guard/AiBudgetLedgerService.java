package com.toolkit.excel.ai.service.guard;

import com.toolkit.excel.ai.config.AiGuardProperties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * 功能 4：按用户日预算账本（Redis）。
 *
 * <p>key = budgetKeyPrefix + uid + ":" + yyyyMMdd（Asia/Shanghai 自然日），
 * value 为当日累计消耗 Token（INCRBYFLOAT 原子累加），每次累加刷新 EXPIRE budgetTtl 自愈。
 * Redis 异常时记录 warn 并 fail-open（读按 0、写入忽略），不阻断主流程。</p>
 */
@Service
public class AiBudgetLedgerService {

    private static final Logger log = LoggerFactory.getLogger(AiBudgetLedgerService.class);

    private static final ZoneId ZONE_SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final StringRedisTemplate redisTemplate;
    private final AiGuardProperties properties;

    public AiBudgetLedgerService(StringRedisTemplate redisTemplate,
                                 AiGuardProperties properties) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
    }

    /** 当日账本 key：budgetKeyPrefix + uid + ":" + Asia/Shanghai 的 yyyyMMdd */
    public String todayKey(String uid) {
        String today = LocalDate.now(ZONE_SHANGHAI).format(DAY_FORMAT);
        return properties.getBudgetKeyPrefix() + uid + ":" + today;
    }

    /** 读取 uid 当日已消耗 Token；Redis 异常时记录 warn 并返回 0（fail-open） */
    public double getTodayUsed(String uid) {
        String key = todayKey(uid);
        try {
            String value = redisTemplate.opsForValue().get(key);
            return value == null ? 0D : Double.parseDouble(value);
        } catch (Exception e) {
            log.warn("[AI_GUARD] 读取日预算账本失败，按 0 处理 uid={} key={} error={}",
                    uid, key, e.getMessage());
            return 0D;
        }
    }

    /** 当日剩余额度 = max(0, dailyBudgetTokens - 已用) */
    public double getRemaining(String uid) {
        double used = getTodayUsed(uid);
        double limit = properties.getDailyBudgetTokens();
        return Math.max(0D, limit - used);
    }

    /**
     * 预算闸检查：已用 >= 上限时记录 [AI_GUARD] budget=denied 日志并抛出 AiBudgetExceededException。
     * 调用方（AiGuardAspect）负责判断 enabled / budgetEnabled / budgetScenes。
     * Redis 异常时 getTodayUsed 返回 0，按放行处理。
     */
    public double checkBudget(String uid) {
        double used = getTodayUsed(uid);
        double limit = properties.getDailyBudgetTokens();
        if (used >= limit) {
            log.info("[AI_GUARD] budget=denied uid={} used={} limit={}",
                    uid, used, limit);
            throw new AiBudgetExceededException("今日 AI 使用额度已用完，请明天再试");
        }
        return used;
    }

    /**
     * 累加本次请求消耗的 Token 并刷新账本 TTL。
     * Redis 异常时记录 warn 并忽略，不影响主流程。
     */
    public void recordTokens(String uid, String scene, long tokens) {
        if (tokens <= 0) {
            return;
        }
        String key = todayKey(uid);
        double limit = properties.getDailyBudgetTokens();
        try {
            Double used = redisTemplate.opsForValue().increment(key, (double) tokens);
            Duration ttl = properties.getBudgetTtl();
            if (ttl != null && !ttl.isNegative() && !ttl.isZero()) {
                redisTemplate.expire(key, ttl);
            }
            log.info("[AI_GUARD] budget=record uid={} scene={} tokens={} used={} limit={}",
                    uid, scene, tokens, used, limit);
        } catch (Exception e) {
            log.warn("[AI_GUARD] 日预算账本累加失败，忽略本次记录 uid={} scene={} tokens={} key={} error={}",
                    uid, scene, tokens, key, e.getMessage());
        }
    }
}
