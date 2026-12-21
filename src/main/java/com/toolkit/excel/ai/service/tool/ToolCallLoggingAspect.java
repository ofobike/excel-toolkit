package com.toolkit.excel.ai.service.tool;

import com.toolkit.excel.ai.service.chat.AiMetricsTracker;
import com.toolkit.excel.ai.security.SensitiveDataMasker;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import java.lang.reflect.Method;
import java.util.Arrays;

/**
 * 统一拦截所有 @Tool 方法，打印工具名、入参、耗时、返回值/异常。
 */
@Aspect
@Component
public class ToolCallLoggingAspect {

    private static final Logger log = LoggerFactory.getLogger(ToolCallLoggingAspect.class);

    private final AiMetricsTracker metricsTracker;

    public ToolCallLoggingAspect(AiMetricsTracker metricsTracker) {
        this.metricsTracker = metricsTracker;
    }

    @Around("@annotation(org.springframework.ai.tool.annotation.Tool)")
    public Object logToolCall(ProceedingJoinPoint pjp) throws Throwable {
        MethodSignature signature = (MethodSignature) pjp.getSignature();
        Method method = signature.getMethod();
        Object[] args = pjp.getArgs();
        String name = method.getDeclaringClass().getSimpleName() + "." + method.getName();

        long start = System.currentTimeMillis();
        log.info("[TOOL_AUDIT] ▶ traceId={} tool={} args={}",
                MDC.get("traceId"), name,
                SensitiveDataMasker.maskAndTruncate(Arrays.toString(args), 200));

        try {
            Object result = pjp.proceed();
            long cost = System.currentTimeMillis() - start;
            metricsTracker.recordToolCall(name, true, cost);
            log.info("[TOOL_AUDIT] ✔ traceId={} tool={} cost={}ms result={}",
                    MDC.get("traceId"), name, cost,
                    SensitiveDataMasker.maskAndTruncate(String.valueOf(result), 300));
            return result;
        } catch (Throwable e) {
            long cost = System.currentTimeMillis() - start;
            metricsTracker.recordToolCall(name, false, cost);
            log.warn("[TOOL_AUDIT] ✘ traceId={} tool={} cost={}ms error={}",
                    MDC.get("traceId"), name, cost,
                    SensitiveDataMasker.maskAndTruncate(e.getMessage(), 300));
            throw e;
        }
    }
}