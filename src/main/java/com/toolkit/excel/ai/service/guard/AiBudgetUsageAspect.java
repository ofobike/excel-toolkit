package com.toolkit.excel.ai.service.guard;

import com.toolkit.excel.ai.service.chat.TokenUsageTracker;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.stereotype.Component;

/**
 * 功能 4：拦截 TokenUsageTracker.record(scene, usage)，把本次 AI 调用的 Token 累加到
 * 当前请求的 AiGuardContext，供 AiGuardAspect 在请求结束时统一写入 Redis 日预算账本。
 * 不修改 TokenUsageTracker 原方法。
 */
@Aspect
@Component
public class AiBudgetUsageAspect {

    @Around("execution(* com.toolkit.excel.ai.service.chat.TokenUsageTracker.record(..))")
    public Object aroundRecord(ProceedingJoinPoint pjp) throws Throwable {
        Usage usage = null;
        for (Object arg : pjp.getArgs()) {
            if (arg instanceof Usage u) {
                usage = u;
                break;
            }
        }
        if (usage != null) {
            long total = toLong(usage.getTotalTokens());
            if (total <= 0) {
                total = toLong(usage.getPromptTokens()) + toLong(usage.getCompletionTokens());
            }
            if (total > 0) {
                AiGuardContext.addTokens(total);
            }
        }
        return pjp.proceed();
    }

    private long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        return 0L;
    }
}
