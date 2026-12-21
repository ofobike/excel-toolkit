package com.toolkit.excel.ai.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 成本与稳定性护栏配置，绑定 Nacos 的 app.ai.guard.*
 * 功能 1/2 使用 enabled、cache*、uid* 相关配置；
 * 功能 3 使用 rateLimitEnabled、rateLimitScenes、rateKeyPrefix、rateCapacity、rateRefillSeconds；
 * 功能 4 使用 budgetEnabled、budgetScenes、budgetTtl、dailyBudgetTokens、budgetKeyPrefix。
 */
@Data
@Component
@RefreshScope
@ConfigurationProperties(prefix = "app.ai.guard")
public class AiGuardProperties {

    /** 总开关 */
    private boolean enabled = true;

    /** 回答缓存开关 */
    private boolean cacheEnabled = true;

    /** 缓存过期时间（TTL 自愈） */
    private Duration cacheTtl = Duration.ofMinutes(30);

    /** Redis 缓存 key 前缀 */
    private String cacheKeyPrefix = "ai:cache:";

    /** 日预算账本 key 前缀（功能 4 使用） */
    private String budgetKeyPrefix = "ai:budget:";

    /** 每日预算闸开关（功能 4 使用，默认开启） */
    private boolean budgetEnabled = true;

    /** 开启每日预算闸的接口场景（功能 4 使用）：chat（/api/chat/ask）、rag（/api/rag/query） */
    private List<String> budgetScenes = new ArrayList<>(List.of("chat", "rag"));

    /** 日预算账本 TTL（自愈，默认保留 2 天） */
    private Duration budgetTtl = Duration.ofDays(2);

    /** 令牌桶 key 前缀（功能 3 使用） */
    private String rateKeyPrefix = "ai:rate:";

    /** 令牌桶限流开关（功能 3 使用，默认开启） */
    private boolean rateLimitEnabled = true;

    /** 开启令牌桶限流的接口场景（功能 3 使用）：chat（/api/chat/ask）、rag（/api/rag/query） */
    private List<String> rateLimitScenes = new ArrayList<>(List.of("chat", "rag"));

    /** uid 请求头名 */
    private String userIdHeader = "X-User-Id";

    /** 没有传 uid 时的兜底用户 */
    private String defaultUserId = "anonymous";

    /** 开启缓存的接口场景：chat（/api/chat/ask）、rag（/api/rag/query） */
    private List<String> cacheScenes = new ArrayList<>(List.of("chat", "rag"));

    /** 令牌桶容量（功能 3 使用，桶内最多令牌数） */
    private int rateCapacity = 20;

    /** 令牌桶补充间隔秒数（功能 3 使用，每 rateRefillSeconds 秒补充 1 个令牌；<=0 表示不补充） */
    private int rateRefillSeconds = 60;

    /** 每个用户每日 Token 预算上限（功能 4 使用，按 Asia/Shanghai 自然日累计） */
    private double dailyBudgetTokens = 50000D;
}