package com.toolkit.excel.ai.service.guard;


/**
 * 功能 4：单次请求内的 Token 累计上下文（ThreadLocal）。
 * 由 AiBudgetUsageAspect 在 TokenUsageTracker.record 被调用时累加，
 * AiGuardAspect 在请求结束时读取并写入 Redis 日预算账本后清理。
 */
public final class AiGuardContext {

    private static final ThreadLocal<Long> TOKENS = new ThreadLocal<>();

    private AiGuardContext() {
    }

    /** 开始一次请求的 Token 累计（清零） */
    public static void begin() {
        TOKENS.set(0L);
    }

    /**
     * 累加本次请求产生的 Token。
     * 未 begin 时不产生任何副作用（不会创建 ThreadLocal 值）。
     */
    public static void addTokens(long tokens) {
        if (tokens <= 0) {
            return;
        }
        Long current = TOKENS.get();
        if (current == null) {
            return;
        }
        TOKENS.set(current + tokens);
    }

    /** 读取本次请求已累计的 Token（未 begin 时为 0） */
    public static long getTokens() {
        Long current = TOKENS.get();
        return current == null ? 0L : current;
    }

    /** 清理 ThreadLocal，防止线程复用串数据 */
    public static void clear() {
        TOKENS.remove();
    }
}
