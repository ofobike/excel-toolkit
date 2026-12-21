package com.toolkit.excel.guard;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.toolkit.excel.config.AiGuardProperties;
import com.toolkit.excel.entity.ApiResponse;
import com.toolkit.excel.entity.ChatRequest;
import com.toolkit.excel.entity.RagQueryRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 护栏 AOP（功能 1/2/3）：
 * 只拦截单轮 chat 和旧 RAG query，做 Redis 回答缓存 + Redis 令牌桶限流；
 * 不改原 Controller，不拦截 /api/rag/versions/**，不影响版本化知识库与流式接口。
 *
 * <p>执行顺序（严格串行）：
 * ① 缓存命中直接返回（不消耗令牌）；
 * ② 缓存未命中后，若 enabled && rateLimitEnabled && rateLimitScenes 包含 scene，
 *    调用令牌桶 tryAcquire，不足抛 AiRateLimitException，允许则继续；
 * ③ 调用原方法 pjp.proceed()；
 * ④ 成功响应写缓存。
 * 缓存关闭时仍会执行限流；问题为空时按原逻辑直接放行。</p>
 */
@Aspect
@Component
public class AiGuardAspect {

    private static final Logger log = LoggerFactory.getLogger(AiGuardAspect.class);

    private final AiGuardProperties properties;
    private final AiAnswerCacheService cacheService;
    private final AiTokenBucketService tokenBucketService;
    private final ObjectMapper objectMapper;

    public AiGuardAspect(AiGuardProperties properties,
                         AiAnswerCacheService cacheService,
                         AiTokenBucketService tokenBucketService,
                         ObjectMapper objectMapper) {
        this.properties = properties;
        this.cacheService = cacheService;
        this.tokenBucketService = tokenBucketService;
        this.objectMapper = objectMapper;
    }

    /** 单轮问答 /api/chat/ask 缓存 + 限流 */
    @Around("execution(* com.toolkit.excel.controller.OpenAIChatController.ask(..))")
    public Object aroundChatAsk(ProceedingJoinPoint pjp) throws Throwable {
        return handle(pjp, "chat");
    }

    /** 旧版知识库问答 /api/rag/query 缓存 + 限流（不含 /api/rag/versions/query） */
    @Around("execution(* com.toolkit.excel.controller.RagController.query(..))")
    public Object aroundRagQuery(ProceedingJoinPoint pjp) throws Throwable {
        return handle(pjp, "rag");
    }

    private Object handle(ProceedingJoinPoint pjp, String scene) throws Throwable {
        if (!properties.isEnabled()) {
            return pjp.proceed();
        }

        String question = null;
        Map<String, Object> params = new LinkedHashMap<>();

        for (Object arg : pjp.getArgs()) {
            if (arg instanceof ChatRequest chatRequest) {
                question = chatRequest.question();
            } else if (arg instanceof RagQueryRequest ragRequest) {
                question = ragRequest.question();
                if (ragRequest.topK() != null) {
                    params.put("topK", ragRequest.topK());
                }
            }
        }

        // 问题为空：保持原逻辑，不做缓存也不占用令牌
        if (!StringUtils.hasText(question)) {
            return pjp.proceed();
        }

        String uid = UserContext.currentUid();

        boolean cacheActive = properties.isCacheEnabled()
                && properties.getCacheScenes() != null
                && properties.getCacheScenes().contains(scene);

        String cacheKey = null;
        if (cacheActive) {
            cacheKey = cacheService.buildKey(scene, uid, question, params);

            // ① 缓存命中：直接返回，不调用模型，也不消耗令牌
            String cachedJson = cacheService.get(cacheKey);
            if (cachedJson != null) {
                try {
                    ApiResponse<Object> cached = objectMapper.readValue(
                            cachedJson, new TypeReference<ApiResponse<Object>>() {
                            });
                    log.info("[AI_GUARD] cache=hit scene={} uid={} key={}",
                            scene, uid, cacheKey);
                    return cached;
                } catch (Exception e) {
                    log.warn("[AI_GUARD] 缓存反序列化失败，按未命中处理 key={} error={}",
                            cacheKey, e.getMessage());
                    cacheService.evict(cacheKey);
                }
            }
        }

        // ② 缓存未命中后（或缓存关闭时）执行令牌桶限流
        if (properties.isRateLimitEnabled()
                && properties.getRateLimitScenes() != null
                && properties.getRateLimitScenes().contains(scene)) {
            AiTokenBucketService.TokenBucketResult bucket =
                    tokenBucketService.tryAcquire(scene, uid);
            if (!bucket.allowed()) {
                // tryAcquire 内部已记录 [AI_GUARD] rate=limited scene=... uid=... remaining=... capacity=... 日志
                throw new AiRateLimitException("请求过于频繁，请稍后再试");
            }
        }

        if (cacheActive && cacheKey != null) {
            log.info("[AI_GUARD] cache=miss scene={} uid={} key={}",
                    scene, uid, cacheKey);
        }

        // ③ 执行原方法
        Object result = pjp.proceed();

        // ④ 仅缓存成功且 data 非空的响应
        if (cacheActive && cacheKey != null
                && result instanceof ApiResponse<?> api
                && api.success()
                && api.data() != null) {
            cacheService.put(cacheKey, result);
            log.info("[AI_GUARD] cache=write scene={} uid={} key={}",
                    scene, uid, cacheKey);
        }

        return result;
    }
}
