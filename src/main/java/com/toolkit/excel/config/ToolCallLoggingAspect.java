package com.toolkit.excel.config;

import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    @Around("@annotation(org.springframework.ai.tool.annotation.Tool)")
    public Object logToolCall(ProceedingJoinPoint pjp) throws Throwable {
        MethodSignature signature = (MethodSignature) pjp.getSignature();
        Method method = signature.getMethod();
        Object[] args = pjp.getArgs();
        String name = method.getDeclaringClass().getSimpleName() + "." + method.getName();

        long start = System.currentTimeMillis();
        log.info("[TOOL_CALL] ▶ {} args={}", name, Arrays.toString(args));

        try {
            Object result = pjp.proceed();
            log.info("[TOOL_CALL] ✔ {} cost={}ms result={}",
                    name, System.currentTimeMillis() - start, result);
            return result;
        } catch (Throwable e) {
            log.warn("[TOOL_CALL] ✘ {} cost={}ms error={}",
                    name, System.currentTimeMillis() - start, e.getMessage());
            throw e;
        }
    }
}