package com.toolkit.excel.ai.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.cloud.context.config.annotation.RefreshScope;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * AI 对话配置，绑定 Nacos 的 app.ai.* 配置。
 * 加 @RefreshScope：Nacos 配置变更时重新创建该 Bean，实现动态刷新。
 */
@Data
@Component
@RefreshScope
@ConfigurationProperties(prefix = "app.ai")
public class AiChatProperties {

    /** 系统提示词模板，支持 {role}、{style} 变量 */
    private String systemPrompt = "你是{role}，{style}。回答控制在 100 字以内。";

    /** 角色设定，填充 systemPrompt 的 {role} */
    private String role = "简洁的中文助手";

    /** 回复风格，填充 systemPrompt 的 {style} */
    private String style = "语气友好、条理清晰";

    /** 用户提示词模板，{question} 为用户问题占位符 */
    private String userTemplate = "{question}";

    /** 采样温度：0~1，越低越稳定，越高越发散 */
    private Double temperature = 0.3;

    /** 会话记忆配置 */
    private Memory memory = new Memory();

    @Data
    public static class Memory {
        /** 滑动窗口最多保留多少条消息 */
        private int maxMessages = 20;
        /** 会话过期时间，每次写入后刷新 */
        private Duration ttl = Duration.ofDays(7);
    }

    /** 流式调用超时：超过该时间没有新数据就终止 */
    private Duration streamTimeout = Duration.ofSeconds(120);

    /** 重试配置 */
    private Retry retry = new Retry();

    /** 限流配置 */
    private RateLimit rateLimit = new RateLimit();

    @Data
    public static class Retry {
        /** 最大尝试次数（含首次） */
        private int maxAttempts = 3;
        /** 首次退避毫秒数，之后按 2 倍递增 */
        private long backoffMillis = 500;
    }

    @Data
    public static class RateLimit {
        /** 是否开启限流 */
        private boolean enabled = true;
        /** 时间窗口内最多请求次数 */
        private int limit = 20;
        /** 时间窗口 */
        private Duration window = Duration.ofMinutes(1);
    }}