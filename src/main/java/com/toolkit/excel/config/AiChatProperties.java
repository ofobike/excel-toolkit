package com.toolkit.excel.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

@Data
@Component
@ConfigurationProperties(prefix = "app.ai")
public class AiChatProperties {
    /** 系统提示词，可在 Nacos 中动态修改 */
    private String systemPrompt = "你是一个简洁的中文助手，回答控制在 100 字以内。";
    /** 会话记忆配置 */
    private Memory memory = new Memory();

    @Data
    public static class Memory {
        /** 滑动窗口最多保留多少条消息 */
        private int maxMessages = 20;
        /** 会话过期时间，每次写入后刷新 */
        private Duration ttl = Duration.ofDays(7);
    }
}
